package com.theglitchh.NothingLand.utils;

import android.text.format.DateUtils;

/** "now", "5 min. ago", "2 hr. ago": Android's own wording, in the phone's language. */
public final class Ago {
    private Ago() {
    }

    public static CharSequence of(long time) {
        long now = System.currentTimeMillis();
        // Under a minute: "now" (with minute steps Android would say "0 minutes ago").
        if (Math.abs(now - time) < DateUtils.MINUTE_IN_MILLIS) {
            return DateUtils.getRelativeTimeSpanString(now, now, DateUtils.SECOND_IN_MILLIS);
        }
        return DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE);
    }
}
