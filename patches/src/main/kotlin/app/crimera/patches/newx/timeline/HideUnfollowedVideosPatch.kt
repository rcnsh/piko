/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.crimera.patches.newx.timeline

import app.crimera.bytecode.Block
import app.crimera.bytecode.Target
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.models.ModelFieldAccessor
import app.crimera.patches.newx.models.fieldForToStringLabel
import app.crimera.patches.newx.models.newXPostMediaModelResolutionPatch
import app.crimera.patches.newx.models.newXPostModelResolutionPatch
import app.crimera.patches.newx.models.newXTimelineModelAdapterPatch
import app.crimera.patches.newx.models.requireSingle
import app.crimera.patches.newx.models.resolveFieldAccessor
import app.crimera.patches.newx.models.resolvedNewXInlineMediaModels
import app.crimera.patches.newx.models.resolvedNewXPostMediaModels
import app.crimera.patches.newx.models.resolvedNewXPostModels
import app.crimera.patches.newx.models.resolvedNewXTimelineModels
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXSettings
import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.crimera.patches.settings.toggle
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.numberOfParameterRegisters
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.cloneMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

private const val EXTENSION = "Lapp/morphe/extension/newx/timeline/HideUnfollowedVideos;"
private const val OBJECT_DESCRIPTOR = "Ljava/lang/Object;"
private const val NOT_A_POST_LABEL = "not_a_post"
private const val NO_FRIENDSHIP_LABEL = "no_friendship"

private object CanonicalPostToStringFingerprint : Fingerprint(
    definingClass = "Lcom/x/models/",
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(string("CanonicalPost(id="), string(", author=")),
)

private object ContextualPostToStringFingerprint : Fingerprint(
    definingClass = "Lcom/x/models/",
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(string("ContextualPost(canonicalPost="), string(", quotedPost=")),
)

private object RepostedPostToStringFingerprint : Fingerprint(
    definingClass = "Lcom/x/models/",
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(string("RePostedPost(canonicalPost="), string(", quotedPost=")),
)

private object FriendshipToStringFingerprint : Fingerprint(
    definingClass = "Lcom/x/models/",
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(string("Friendship(isFollowedByMe=")),
)

@Suppress("unused")
val newXHideUnfollowedVideosPatch =
    patch(
        name = "NewX: Hide videos from accounts you don't follow",
        description = "Removes video posts by accounts you don't follow from the NewX For you timeline.",
    ) {
        unsupportedOnMount()
        compatibleWith(COMPATIBILITY_NEW_X)
        category("NewX patches")
        dependsOn(
            newXTimelineModelAdapterPatch,
            newXPostModelResolutionPatch,
            newXPostMediaModelResolutionPatch,
            newXTimelineFilterPatch,
        )
        newXSettings {
            category(Categories.CONTENT) {
                toggle(
                    id = "newx.content.hide_unfollowed_videos",
                    strings = settingStrings("piko_newx_hide_unfollowed_videos"),
                    order = 265,
                    defaultValue = true,
                )
            }
        }

        execute {
            val timelineModels = resolvedNewXTimelineModels()
            val postModels = resolvedNewXPostModels()
            val mediaModels = resolvedNewXPostMediaModels()
            val videoDescriptor = resolvedNewXInlineMediaModels().videoMediaDescriptor

            val canonicalPostMatch =
                CanonicalPostToStringFingerprint.requireSingle("canonical post model")
            if (canonicalPostMatch.originalClassDef.type != postModels.canonicalPostDescriptor) {
                throw PatchException(
                    "NewX canonical-post model disagrees with the shared resolver: " +
                        "${canonicalPostMatch.originalClassDef.type} vs ${postModels.canonicalPostDescriptor}",
                )
            }
            val authorField = canonicalPostMatch.fieldForToStringLabel(", author=")

            val friendshipMatch = FriendshipToStringFingerprint.requireSingle("friendship model")
            val friendshipDescriptor = friendshipMatch.originalClassDef.type
            val followedByMeField =
                firstBooleanReadAfterLabel(friendshipMatch.originalMethod, friendshipDescriptor, "Friendship(isFollowedByMe=")
            val friendshipGetter = resolveZeroArgGetter(authorField.type, friendshipDescriptor)

            val contextualMatch = ContextualPostToStringFingerprint.requireSingle("contextual post model")
            if (contextualMatch.originalClassDef.type != postModels.contextualPostDescriptor) {
                throw PatchException(
                    "NewX contextual-post model disagrees with the shared resolver: " +
                        "${contextualMatch.originalClassDef.type} vs ${postModels.contextualPostDescriptor}",
                )
            }
            val quotedPostField = contextualMatch.fieldForToStringLabel(", quotedPost=")
            val repostedMatch = RepostedPostToStringFingerprint.requireSingle("reposted post model")
            if (repostedMatch.originalClassDef.type != postModels.contextualRepostedPostField.type) {
                throw PatchException(
                    "NewX reposted-post model disagrees with the shared resolver: " +
                        "${repostedMatch.originalClassDef.type} vs ${postModels.contextualRepostedPostField.type}",
                )
            }
            val repostedQuotedPostField = repostedMatch.fieldForToStringLabel(", quotedPost=")

            val extension = mutableClassDefBy(EXTENSION)

            // Timeline post item -> ContextualPost, or null when it holds something else.
            val postResult =
                mutableClassDefBy(timelineModels.postDescriptor)
                    .resolveFieldAccessor(timelineModels.postResultField, "timeline post result")
            extension.patchHelper("contextualPost", extraRegisters = 1) { item, _, check ->
                instanceOf(check, item, timelineModels.postDescriptor)
                ifEqz(check, Target.Local(NOT_A_POST_LABEL))
                checkCast(item, timelineModels.postDescriptor)
                read(postResult, item)
                instanceOf(check, item, postModels.contextualPostDescriptor)
                ifEqz(check, Target.Local(NOT_A_POST_LABEL))
                returnObject(item)
                label(NOT_A_POST_LABEL)
                constInt(check, 0)
                returnObject(check)
            }

            extension.patchFieldHelper(
                "canonicalPost",
                postModels.contextualPostDescriptor,
                postModels.contextualCanonicalPostField,
            )
            extension.patchHelper("isContextualPost", extraRegisters = 0) { value, _, _ ->
                instanceOf(value, value, postModels.contextualPostDescriptor)
                returnValue(value)
            }
            extension.patchFieldHelper(
                "quotedPost",
                postModels.contextualPostDescriptor,
                quotedPostField,
            )
            extension.patchFieldHelper(
                "repostedQuotedPost",
                postModels.contextualRepostedPostField.type,
                repostedQuotedPostField,
            )
            extension.patchFieldHelper(
                "repostedPost",
                postModels.contextualPostDescriptor,
                postModels.contextualRepostedPostField,
            )
            extension.patchFieldHelper(
                "repostedCanonicalPost",
                postModels.contextualRepostedPostField.type,
                postModels.repostedCanonicalPostField,
            )
            extension.patchFieldHelper(
                "postMedia",
                postModels.canonicalPostDescriptor,
                mediaModels.canonicalPostMediaField,
            )
            extension.patchFieldHelper(
                "postAuthor",
                postModels.canonicalPostDescriptor,
                authorField,
            )

            extension.patchHelper("authorFriendship", extraRegisters = 0) { author, _, _ ->
                checkCast(author, authorField.type)
                if (classDefByOrNull(authorField.type)?.let { AccessFlags.INTERFACE.isSet(it.accessFlags) } == true) {
                    invokeInterface(friendshipGetter, author)
                } else {
                    invokeVirtual(friendshipGetter, author)
                }
                moveResult(author, friendshipDescriptor)
                returnObject(author)
            }

            extension.patchHelper("isFollowedByMe", extraRegisters = 0) { friendship, _, _ ->
                checkCast(friendship, friendshipDescriptor)
                iget(friendship, friendship, followedByMeField)
                returnValue(friendship)
            }

            extension.patchHelper("isVideoMedia", extraRegisters = 0) { media, _, _ ->
                instanceOf(media, media, videoDescriptor)
                returnValue(media)
            }

            // The timeline result constructor: p1 is the timeline type, p2 its items. Inserted at
            // the head, ahead of the shared timeline filter's own hook.
            val constructor =
                requireExactlyOne(
                    "NewX timeline success constructor",
                    NewXTimelineSuccessFingerprint.scopedMatchAll(),
                ).method
            val typeRegister = constructor.p0Register + 1
            val itemsRegister = constructor.p0Register + 2
            constructor.insertHook(index = 0, relocateBranchTargets = false) {
                invokeStatic(
                    methodReference("$EXTENSION->filter($OBJECT_DESCRIPTOR$OBJECT_DESCRIPTOR)$OBJECT_DESCRIPTOR"),
                    typeRegister,
                    itemsRegister,
                )
                moveResult(itemsRegister, OBJECT_DESCRIPTOR)
            }
        }
    }

/**
 * isFollowedByMe is the first field Friendship.toString prints. R8 outlines the appends into a
 * shared static formatter in some builds, so the label and its value don't sit next to each other;
 * in both shapes, though, the first boolean read of the model after the label is that field.
 */
private fun firstBooleanReadAfterLabel(method: Method, owner: String, label: String): FieldReference {
    val instructions = method.implementation?.instructions?.toList()
        ?: throw PatchException("NewX friendship toString has no body")
    val labelIndex = instructions.indexOfFirst { instruction ->
        instruction.opcode == Opcode.CONST_STRING &&
            ((instruction as ReferenceInstruction).reference as StringReference).string == label
    }
    if (labelIndex < 0) throw PatchException("NewX friendship toString has no '$label' label")
    return instructions.drop(labelIndex + 1).firstNotNullOfOrNull { instruction ->
        if (instruction.opcode != Opcode.IGET_BOOLEAN) return@firstNotNullOfOrNull null
        val field = (instruction as ReferenceInstruction).reference as FieldReference
        field.takeIf { it.definingClass == owner }
    } ?: throw PatchException("NewX friendship toString reads no boolean after '$label'")
}

/** Finds the zero-argument getter returning [returnType] on [descriptor] or its supertypes. */
private fun resolveZeroArgGetter(descriptor: String, returnType: String): MethodReference {
    val seen = mutableSetOf<String>()
    val queue = ArrayDeque(listOf(descriptor))
    while (queue.isNotEmpty()) {
        val type = queue.removeFirst()
        if (!seen.add(type)) continue
        val classDef = classDefByOrNull(type) ?: continue
        val matches =
            classDef.methods.filter { method ->
                method.parameterTypes.isEmpty() &&
                    method.returnType == returnType &&
                    !AccessFlags.STATIC.isSet(method.accessFlags)
            }
        if (matches.size > 1) {
            throw PatchException("Expected one NewX $returnType getter on $type, found ${matches.size}")
        }
        if (matches.size == 1) {
            return ImmutableMethodReference(descriptor, matches.single().name, emptyList(), returnType)
        }
        queue.addAll(classDef.interfaces)
        classDef.superclass?.let(queue::add)
    }
    throw PatchException("NewX author type $descriptor has no $returnType getter")
}

private fun Block.read(accessor: ModelFieldAccessor, register: Int) {
    val getter = accessor.getter
    if (getter == null) {
        iget(register, register, accessor.field)
    } else {
        invokeVirtual(getter, register)
        moveResult(register, accessor.field.type)
    }
}

/**
 * Replaces the body of the extension's static helper [name] (one Object parameter). The block
 * gets p0, then two local registers when [extraRegisters] is 1 (the second is a scratch for type
 * checks), otherwise p0 for all three.
 */
private fun MutableClass.patchHelper(
    name: String,
    extraRegisters: Int,
    body: Block.(value: Int, work: Int, check: Int) -> Unit,
) {
    val stub =
        requireExactlyOne(
            "NewX hide-unfollowed-videos helper $name",
            methods.filter { method ->
                method.name == name &&
                    method.parameterTypes.map(CharSequence::toString) == listOf(OBJECT_DESCRIPTOR) &&
                    AccessFlags.STATIC.isSet(method.accessFlags)
            },
        )
    val method: MutableMethod =
        if (extraRegisters == 0) {
            stub
        } else {
            stub.cloneMutable(additionalRegisters = stub.numberOfParameterRegisters + extraRegisters).also {
                methods.remove(stub)
                methods.add(it)
            }
        }
    val value = method.p0Register
    val scratch = if (extraRegisters == 0) value else 0
    method.insertHook(0, relocateBranchTargets = false) {
        body(value, scratch, scratch)
    }
}

private fun MutableClass.patchFieldHelper(
    name: String,
    ownerDescriptor: String,
    field: FieldReference,
) {
    val accessor = mutableClassDefBy(ownerDescriptor).resolveFieldAccessor(field, "$name source field")
    patchHelper(name, extraRegisters = 0) { value, _, _ ->
        checkCast(value, ownerDescriptor)
        read(accessor, value)
        returnObject(value)
    }
}
