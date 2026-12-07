/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.newx.timeline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.crimera.settings.SettingsRegistry;
import app.morphe.extension.newx.settings.NewXLogger;

/**
 * Drops video posts by accounts you don't follow from the For you timeline. Following,
 * Subscriptions, lists, profiles, search and threads are untouched.
 *
 * Only For you: X fills a missing friendship with all-false flags, so "not followed" also covers
 * your own posts and authors whose relationship data is missing. On Following every top-level
 * author is followed or you, so filtering there could only hide the wrong posts.
 *
 * The patch calls {@link #filter} from the timeline result constructor with the timeline type
 * and its items. The video can be on the post, on the post it reposts, or on the post either of
 * those quotes. The post is judged by its top-level author (the reposter or quoter), so a video
 * someone you follow reposted or quoted stays. Anything else unknown fails open.
 *
 * The helpers below are stubs; the patch fills them in with reads of X's obfuscated models,
 * resolved at patch time from the models' toString labels.
 */
@SuppressWarnings("unused")
public final class HideUnfollowedVideos {
    static final String SETTING_KEY = "newx.content.hide_unfollowed_videos";

    private static final String FOR_YOU = "FOR_YOU";

    private static boolean loggedFailure;

    private HideUnfollowedVideos() {
    }

    /** Called with the timeline result constructor's type and items; returns the items to keep. */
    public static Object filter(Object timelineType, Object timelineItems) {
        try {
            if (!(timelineItems instanceof List<?> items) || items.isEmpty()) return timelineItems;
            if (!(timelineType instanceof Enum<?> type) || !FOR_YOU.equals(type.name())) {
                return timelineItems;
            }
            if (!isEnabled()) return timelineItems;

            List<Object> kept = null;
            for (int index = 0; index < items.size(); index++) {
                Object item = items.get(index);
                if (shouldHide(item)) {
                    if (kept == null) kept = new ArrayList<>(items.subList(0, index));
                } else if (kept != null) {
                    kept.add(item);
                }
            }
            return kept == null ? timelineItems : Collections.unmodifiableList(kept);
        } catch (Throwable throwable) {
            logOnce(throwable);
            return timelineItems;
        }
    }

    private static boolean isEnabled() {
        if (!SettingsRegistry.isRegistered(SETTING_KEY)) return false;
        return SettingsRegistry.getBooleanOrDefault(SETTING_KEY, true);
    }

    static boolean shouldHide(Object item) {
        Object contextual = contextualPost(item);
        if (contextual == null) return false;
        Object canonical = canonicalPost(contextual);
        if (canonical == null) return false;

        if (!hasVideo(canonical) && !quotesVideo(quotedPost(contextual))) {
            Object reposted = repostedPost(contextual);
            if (reposted == null) return false;
            Object repostedCanonical = repostedCanonicalPost(reposted);
            boolean repostHasVideo = repostedCanonical != null && hasVideo(repostedCanonical);
            if (!repostHasVideo && !quotesVideo(repostedQuotedPost(reposted))) return false;
        }

        // The top-level post's author is the reposter for a repost.
        Object author = postAuthor(canonical);
        if (author == null) return false;
        Object friendship = authorFriendship(author);
        if (friendship == null) return false;
        return !isFollowedByMe(friendship);
    }

    /** A quoted post is a ContextualPost when available; tombstones and the like aren't. */
    private static boolean quotesVideo(Object quoted) {
        if (quoted == null || !isContextualPost(quoted)) return false;
        Object canonical = canonicalPost(quoted);
        return canonical != null && hasVideo(canonical);
    }

    private static boolean hasVideo(Object canonicalPost) {
        Object media = postMedia(canonicalPost);
        if (!(media instanceof Iterable<?> items)) return false;
        for (Object item : items) {
            if (item != null && isVideoMedia(item)) return true;
        }
        return false;
    }

    private static void logOnce(Throwable throwable) {
        if (loggedFailure) return;
        loggedFailure = true;
        NewXLogger.printException(() -> "HideUnfollowedVideos failed; showing posts unfiltered", throwable);
    }

    // Patched helpers. Each stub returns the fail-open value until the patch fills it in.

    /** Timeline post item to its ContextualPost, or null when the item isn't a post. */
    static Object contextualPost(Object timelineItem) {
        return null;
    }

    static Object canonicalPost(Object contextualPost) {
        return null;
    }

    static boolean isContextualPost(Object value) {
        return false;
    }

    static Object quotedPost(Object contextualPost) {
        return null;
    }

    static Object repostedQuotedPost(Object repostedPost) {
        return null;
    }

    static Object repostedPost(Object contextualPost) {
        return null;
    }

    static Object repostedCanonicalPost(Object repostedPost) {
        return null;
    }

    static Object postMedia(Object canonicalPost) {
        return null;
    }

    static Object postAuthor(Object canonicalPost) {
        return null;
    }

    static Object authorFriendship(Object author) {
        return null;
    }

    static boolean isFollowedByMe(Object friendship) {
        return true;
    }

    static boolean isVideoMedia(Object media) {
        return false;
    }
}
