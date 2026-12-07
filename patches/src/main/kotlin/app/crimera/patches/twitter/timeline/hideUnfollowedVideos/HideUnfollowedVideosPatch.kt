/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.crimera.patches.twitter.timeline.hideUnfollowedVideos

import app.crimera.patches.twitter.ads.timelineEntryHook.timelineEntryHookPatch
import app.crimera.patches.twitter.misc.settings.settingsPatch
import app.crimera.patches.twitter.utils.Constants.COMPATIBILITY_X
import app.crimera.patches.twitter.utils.Constants.PATCHES_DESCRIPTOR
import app.crimera.patches.twitter.utils.enableSettings
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS = "$PATCHES_DESCRIPTOR/HideUnfollowedVideos;"

// GraphQL URT timeline reader. Its field `a` is the reader config, whose boolean `f`
// is true for the home timelines. Obfuscated names, valid for the supported X version.
private object GraphQlTimelineReaderParseFingerprint : Fingerprint(
    definingClass = "Lcom/twitter/api/legacy/request/urt/graphql/b;",
    name = "parse",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Lcom/fasterxml/jackson/core/h;"),
)

@Suppress("unused")
val hideUnfollowedVideosPatch =
    patch(
        name = "Hide videos from accounts you don't follow",
        description = "Adds an option to remove video posts by accounts you don't follow from the home timeline.",
    ) {
        compatibleWith(COMPATIBILITY_X)
        dependsOn(timelineEntryHookPatch, settingsPatch)

        execute {
            val method = GraphQlTimelineReaderParseFingerprint.method

            // The reader parses a whole timeline response on one thread. Mark the thread
            // for the parse so the entry hook knows whether the entries belong to home.
            // The return and the throw each follow the reader's own cleanup call, which is
            // the jump target, so code inserted right before them runs on every exit.
            val exits =
                method.instructions
                    .filter { it.opcode == Opcode.RETURN_OBJECT || it.opcode == Opcode.THROW }
                    .map { it.location.index }
            if (exits.isEmpty()) throw PatchException("No exits found in the timeline reader")

            exits.sortedDescending().forEach { index ->
                method.addInstruction(index, "invoke-static {}, $EXTENSION_CLASS->onTimelineParseEnd()V")
            }
            method.addInstruction(0, "invoke-static {p0}, $EXTENSION_CLASS->onTimelineParseStart(Ljava/lang/Object;)V")

            enableSettings("hideUnfollowedVideos")
        }
    }
