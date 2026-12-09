package io.github.omniland.fake;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.widget.RemoteViews;

/**
 * Does one thing per start, chosen by the "do" extra, then closes:
 *
 *   music / music_stop       a playing media session (MusicService)
 *   message                  a chat message (MessagingStyle), optionally a group
 *   call                     a ringing VoIP call like WhatsApp's (Decline / Answer)
 *   ongoing_call             a call in progress like Samsung's (Speaker / Mute / End call);
 *                            extras: no_category (as some makers' dialers post it),
 *                            speaker / mute / end (button labels)
 *   timer                    a running countdown drawn in a custom view, like Samsung Clock;
 *                            extras: ongoing (default true), standard (a standard
 *                            chronometer instead of the custom view), channel,
 *                            pause / second (button labels)
 *   probe                    start watching the flashlight (ProbeService)
 *   clear                    remove this app's notifications
 *
 * Every step is logged with the tag OmniFake so the test can follow along.
 */
public class Fake extends Activity {
    static final String TAG = "OmniFake";
    static final String CHANNEL = "fake";
    static final String CHANNEL_QUIET = "fake_quiet";

    static final int ID_MESSAGE = 101;
    static final int ID_CALL = 102;
    static final int ID_ONGOING_CALL = 103;
    static final int ID_TIMER = 104;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            run(getIntent());
        } catch (Throwable t) {
            Log.e(TAG, getPackageName() + " failed", t);
        }
        finish();
    }

    private void run(Intent in) {
        String what = in.getStringExtra("do");
        if (what == null) what = "open";
        Log.i(TAG, getPackageName() + " do=" + what);
        NotificationManager nm = getSystemService(NotificationManager.class);
        channels(this, nm);
        switch (what) {
            case "music":
                startForegroundService(new Intent(this, MusicService.class).putExtras(in));
                break;
            case "music_stop":
                stopService(new Intent(this, MusicService.class));
                break;
            case "message":
                nm.notify(ID_MESSAGE, message(in));
                break;
            case "call":
                nm.notify(ID_CALL, ringingCall(in));
                break;
            case "ongoing_call":
                nm.notify(ID_ONGOING_CALL, ongoingCall(in));
                break;
            case "timer":
                nm.notify(ID_TIMER, timer(in));
                break;
            case "probe":
                startForegroundService(new Intent(this, ProbeService.class));
                break;
            case "clear":
                nm.cancelAll();
                break;
            default:
                // Opened from the launcher or from the island: nothing to do.
                break;
        }
    }

    static void channels(Context c, NotificationManager nm) {
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Fake", NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel(CHANNEL_QUIET, "Fake quiet", NotificationManager.IMPORTANCE_LOW));
    }

    private static String extra(Intent in, String key, String def) {
        String v = in.getStringExtra(key);
        return v == null || v.isEmpty() ? def : v.replace('_', ' ');
    }

    /** A button that opens this app (logged), or clears for Decline / End call / Cancel. */
    private PendingIntent button(String name, int request) {
        Intent i = new Intent(this, Fake.class)
                .putExtra("do", name.equals("Decline") || name.equals("End call") || name.equals("Cancel") ? "clear" : "open")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(this, request, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent open(int request) {
        Intent i = new Intent(this, Fake.class).putExtra("do", "open").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(this, request, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification message(Intent in) {
        String sender = extra(in, "sender", "Alice");
        String text = extra(in, "text", "See you at eight?");
        String group = in.getStringExtra("group");
        boolean groupFlag = in.getBooleanExtra("group_flag", true);
        Person me = new Person.Builder().setName("You").build();
        Person from = new Person.Builder().setName(sender).build();
        Notification.MessagingStyle style = new Notification.MessagingStyle(me);
        if (group != null) {
            style.setConversationTitle(group.replace('_', ' '));
            // WhatsApp marks groups; Telegram often leaves the flag off and only sets a title.
            style.setGroupConversation(groupFlag);
        }
        style.addMessage(text, System.currentTimeMillis(), from);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(group != null ? group.replace('_', ' ') : sender)
                .setContentText(group != null ? sender + ": " + text : text)
                .setStyle(style)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setContentIntent(open(1))
                .setAutoCancel(true)
                .build();
    }

    /** Ringing VoIP call: not ongoing, no CallStyle, only Decline / Answer buttons. */
    private Notification ringingCall(Intent in) {
        String caller = extra(in, "caller", "Budi");
        String decline = extra(in, "decline", "Decline");
        String answer = extra(in, "answer", "Answer");
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.sym_call_incoming)
                .setContentTitle(caller)
                .setContentText(extra(in, "text", "Incoming voice call"))
                .setCategory(Notification.CATEGORY_CALL)
                .setContentIntent(open(2))
                .addAction(new Notification.Action.Builder(null, decline, button("Decline", 3)).build())
                .addAction(new Notification.Action.Builder(null, answer, button("Answer", 4)).build())
                .build();
    }

    /** Call in progress: ongoing, counting up from when it started. */
    private Notification ongoingCall(Intent in) {
        Notification.Builder b = new Notification.Builder(this, CHANNEL_QUIET)
                .setSmallIcon(android.R.drawable.sym_call_outgoing)
                .setContentTitle(extra(in, "caller", "Mom"))
                .setContentText(extra(in, "text", "Ongoing call"))
                .setOngoing(true)
                .setUsesChronometer(true)
                .setWhen(System.currentTimeMillis() - 5_000)
                .setContentIntent(open(5))
                .addAction(new Notification.Action.Builder(null, extra(in, "speaker", "Speaker"), button("Speaker", 6)).build())
                .addAction(new Notification.Action.Builder(null, extra(in, "mute", "Mute"), button("Mute", 7)).build())
                .addAction(new Notification.Action.Builder(null, extra(in, "end", "End call"), button("End call", 8)).build());
        if (!in.getBooleanExtra("no_category", false)) b.setCategory(Notification.CATEGORY_CALL);
        return b.build();
    }

    /** Countdown drawn in a custom view, with the standard "when" left at now. */
    private Notification timer(Intent in) {
        int seconds = in.getIntExtra("seconds", 300);
        String channel = CHANNEL_QUIET;
        String name = in.getStringExtra("channel");
        if (name != null && !name.isEmpty()) {
            // A channel named like the clock app's own ("Timers"), which OmniLand reads.
            channel = "fake_" + name.toLowerCase().replace(' ', '_');
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(channel, name.replace('_', ' '), NotificationManager.IMPORTANCE_LOW));
        }
        Notification.Builder b = new Notification.Builder(this, channel)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setOngoing(in.getBooleanExtra("ongoing", true))
                .setContentIntent(open(9))
                .addAction(new Notification.Action.Builder(null, extra(in, "pause", "Pause"), button("Pause", 10)).build())
                .addAction(new Notification.Action.Builder(null, extra(in, "second", "Cancel"), button("Cancel", 11)).build());
        if (in.getBooleanExtra("standard", false)) {
            // The standard fields: a counting-down chronometer ending at "when".
            b.setContentTitle(extra(in, "title", "Timer"))
                    .setWhen(System.currentTimeMillis() + seconds * 1000L)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true);
        } else {
            RemoteViews view = new RemoteViews(getPackageName(), R.layout.timer_view);
            view.setChronometer(R.id.timer_chrono, SystemClock.elapsedRealtime() + seconds * 1000L, null, true);
            view.setChronometerCountDown(R.id.timer_chrono, true);
            b.setCustomContentView(view)
                    .setStyle(new Notification.DecoratedCustomViewStyle())
                    .setShowWhen(false);
        }
        return b.build();
    }
}
