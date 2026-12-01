package com.nitulshah.nudge

/**
 * Default app lists. Both are only starting points: users can edit them, and a
 * package that isn't installed is simply never seen.
 */
object AppLists {

    /**
     * Feed-style apps where scrolling tends to run on. Time spent in these is the
     * Standard-mode activity signal, and opening one is when Precision mode asks
     * to resume scroll tracking after a pause.
     */
    val defaultFeedApps: Set<String> = linkedSetOf(
        "com.instagram.android",        // Instagram
        "com.instagram.barcelona",      // Threads
        "com.google.android.youtube",   // YouTube
        "com.reddit.frontpage",         // Reddit
        "com.twitter.android",          // X
        "com.x.android",                // X (new package)
        "com.facebook.katana",          // Facebook
        "com.snapchat.android",         // Snapchat
        "com.linkedin.android",         // LinkedIn
        "com.pinterest",                // Pinterest
        "com.whatsapp",                 // WhatsApp
        "org.telegram.messenger",       // Telegram
        "com.zhiliaoapp.musically",     // TikTok
        "com.ss.android.ugc.trill",     // TikTok (some regions)
        "in.mohalla.sharechat",         // ShareChat
        "in.mohalla.video"              // Moj
    )

    /**
     * Apps known to refuse to run while a third-party accessibility service is on.
     * Kept short on purpose: pausing tracking has a cost (the user has to resume
     * it), so only apps confirmed to block Nudge are listed. Users add the rest.
     */
    val defaultConflictApps: Set<String> = linkedSetOf(
        "com.snapwork.hdfc",            // HDFC Bank
        "cris.org.in.prs.ima"           // IRCTC Rail Connect
    )
}
