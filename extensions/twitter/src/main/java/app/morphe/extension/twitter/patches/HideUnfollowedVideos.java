/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.twitter.patches;

import com.twitter.api.legacy.request.urt.graphql.b;
import com.twitter.model.core.entity.c0;
import com.twitter.model.core.entity.d0;
import com.twitter.model.core.entity.g1;
import com.twitter.model.core.entity.i1;
import com.twitter.model.core.entity.k1;
import com.twitter.model.json.timeline.urt.JsonTimelineEntry;
import com.twitter.model.json.timeline.urt.JsonTimelineItem;
import com.twitter.model.json.timeline.urt.JsonTimelineTweet;

import java.util.List;

import app.morphe.extension.crimera.PikoUtils;
import app.morphe.extension.twitter.Pref;
import app.morphe.extension.twitter.settings.SettingsStatus;

/**
 * Drops video posts by accounts you don't follow from the home timelines
 * (For you, Following, Subscriptions). Profiles, search, lists and replies are untouched.
 *
 * Every timeline response is parsed on one thread by the GraphQL URT reader, which knows
 * whether it is reading a home timeline and whose it is. The patch marks that thread with the
 * timeline owner's id for the length of the parse, and {@link #shouldHide} only filters
 * entries parsed while it is marked.
 *
 * A repost is judged by the reposter, not the original author: a video reposted by someone
 * you follow, or by you, stays.
 *
 * Field names are obfuscated and pinned to the supported X version; see the stubs in
 * extensions/twitter/stub. Anything unexpected fails open: the post is shown.
 */
@SuppressWarnings("unused")
public final class HideUnfollowedVideos {
    private static final int FRIENDSHIP_FOLLOWING = 1;
    private static final int FRIENDSHIP_UNKNOWN = 128;

    private static final boolean enabled =
            SettingsStatus.hideUnfollowedVideos && Pref.hideUnfollowedVideos();

    // Id of the account whose home timeline this thread is parsing; unset otherwise.
    private static final ThreadLocal<Long> parsingHomeOf = new ThreadLocal<>();

    private static boolean loggedFailure;

    private HideUnfollowedVideos() {}

    /** Called at the start of the GraphQL URT reader's parse. */
    public static void onTimelineParseStart(Object reader) {
        if (!enabled) return;
        try {
            com.twitter.model.timeline.urt.z3.b config = ((b) reader).a;
            if (config.f) {
                parsingHomeOf.set(config.a);
            } else {
                parsingHomeOf.remove();
            }
        } catch (Throwable t) {
            parsingHomeOf.remove();
            logOnce(t);
        }
    }

    /** Called before the GraphQL URT reader's parse returns or throws. */
    public static void onTimelineParseEnd() {
        if (!enabled) return;
        parsingHomeOf.remove();
    }

    static boolean shouldHide(JsonTimelineEntry entry) {
        if (!enabled) return false;
        Long owner = parsingHomeOf.get();
        if (owner == null) return false;
        try {
            if (!(entry.c instanceof JsonTimelineItem)) return false;
            Object content = ((JsonTimelineItem) entry.c).a;
            if (!(content instanceof JsonTimelineTweet)) return false;
            Object result = ((JsonTimelineTweet) content).a;
            if (!(result instanceof com.twitter.model.core.b.a)) return false;
            com.twitter.model.core.b.a tweet = (com.twitter.model.core.b.a) result;

            if (!hasVideo(tweet)) return false;

            com.twitter.model.core.p.a repost = tweet.g.C;
            if (repost != null) {
                // The reposter wasn't in the response: we can't tell, so show it.
                if (repost.c == null) return false;
                return isUnfollowed(repost.f, repost.b, owner);
            }
            k1 author = tweet.a;
            if (author == null) return false;
            return isUnfollowed(author.n1, author.a, owner);
        } catch (Throwable t) {
            logOnce(t);
            return false;
        }
    }

    private static boolean isUnfollowed(int friendship, long userId, long owner) {
        // X didn't say whether we follow them: show the post.
        if ((friendship & FRIENDSHIP_UNKNOWN) != 0) return false;
        if ((friendship & FRIENDSHIP_FOLLOWING) != 0) return false;
        return userId != owner;
    }

    private static boolean hasVideo(com.twitter.model.core.b.a tweet) {
        if (tweet.g == null) return false;
        g1 text = tweet.g.y;
        if (text == null) return false;
        i1 entities = text.f;
        if (entities == null) return false;
        d0 media = entities.g;
        if (media == null) return false;
        List<?> items = media.a;
        if (items == null) return false;
        for (Object item : items) {
            if (item instanceof c0 && ((c0) item).p == c0.d.VIDEO) return true;
        }
        return false;
    }

    private static void logOnce(Throwable t) {
        if (loggedFailure) return;
        loggedFailure = true;
        PikoUtils.logger(t);
    }
}
