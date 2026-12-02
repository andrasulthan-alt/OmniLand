package com.theglitchh.NothingLand.core;

import org.json.JSONObject;

/** Update check rules from the Rust core ("update.*"). */
public final class UpdateCore {
    private UpdateCore() {
    }

    /** GitHub's "latest release" API address for a repo ("owner/name"). */
    public static String apiUrl(String repo) {
        JSONObject r = Native.run("update.url", Native.obj("repo", repo));
        String fallback = "https://api.github.com/repos/" + repo + "/releases/latest";
        return r == null ? fallback : r.optString("api", fallback);
    }

    /** The result of reading a release. */
    public static final class Result {
        /** The release is newer than this app. */
        public boolean newer;
        /** Post the system notification (newer and not announced before). */
        public boolean notify;
        public String tag = "";
        public String name = "a new version";
        public String url;
    }

    /**
     * Reads GitHub's release JSON. {@code lastNotified} is the tag of the last
     * notification posted, or null. Returns null when the core is missing.
     */
    public static Result check(JSONObject release, int versionCode, String versionName, String repo,
                               String lastNotified) {
        JSONObject r = Native.run("update.check", Native.obj(
                "release", release, "version_code", versionCode, "version_name", versionName,
                "repo", repo, "last_notified", lastNotified));
        if (r == null) return null;
        Result res = new Result();
        res.newer = r.optBoolean("newer", false);
        res.notify = r.optBoolean("notify", false);
        res.tag = r.optString("tag", "");
        res.name = r.optString("name", "a new version");
        res.url = r.optString("url", "https://github.com/" + repo + "/releases/latest");
        return res;
    }
}
