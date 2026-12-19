package app.htmlapp;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.CommandButton;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaNotification;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.List;

/**
 * Owns the real player. Runs as a foreground "mediaPlayback" service, so audio keeps playing
 * with the screen off or the app in the background, and the system shows the interactive
 * media notification (Samsung / One UI style with seek bar and controls).
 */
public class PlaybackService extends MediaSessionService {
    private MediaSession session;
    private ExoPlayer player;

    /** Start time (seconds) of every verse, set by the reader screen (same process). Used by the notification's previous / next buttons. */
    static volatile double[] LINE_T = null;
    /** Tracking offset in ms (same one the reader uses). */
    static volatile int OFF = 0;

    /** Previous / next VERSE instead of ±10 seconds. */
    private void jump(int dir) {
        double[] t = LINE_T;
        if (player == null) return;
        if (t == null || t.length == 0) { if (dir > 0) player.seekForward(); else player.seekBack(); return; }
        double now = (player.getCurrentPosition() + OFF) / 1000.0;
        int cur = 0;
        for (int i = 0; i < t.length; i++) if (t[i] <= now + .05) cur = i;
        int to;
        if (dir > 0) to = Math.min(t.length - 1, cur + 1);
        else to = (now - t[cur] > 1.2 || cur == 0) ? cur : cur - 1;
        player.seekTo(Math.max(0, (long) ((t[to] - .15) * 1000) - OFF));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                        .setUsage(C.USAGE_MEDIA)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .build();
        player.setRepeatMode(Player.REPEAT_MODE_OFF);

        // Samsung One UI shows the status-bar chip / live notification only for notifications that
        // are flagged ONGOING while playing. Media3's default one is not, so wrap it and set the flag.
        final DefaultMediaNotificationProvider base = new DefaultMediaNotificationProvider(this);
        setMediaNotificationProvider(new MediaNotification.Provider() {
            @Override
            public MediaNotification createNotification(MediaSession mediaSession,
                                                        ImmutableList<CommandButton> customLayout,
                                                        MediaNotification.ActionFactory actionFactory,
                                                        MediaNotification.Provider.Callback callback) {
                MediaNotification n = base.createNotification(mediaSession, customLayout, actionFactory, callback);
                Player p = mediaSession.getPlayer();
                int st = p.getPlaybackState();
                if (p.getPlayWhenReady() && st != Player.STATE_ENDED && st != Player.STATE_IDLE) {
                    n.notification.flags |= Notification.FLAG_ONGOING_EVENT | Notification.FLAG_NO_CLEAR;
                }
                return n;
            }

            @Override
            public boolean handleCustomCommand(MediaSession mediaSession, String action, Bundle extras) {
                return base.handleCustomCommand(mediaSession, action, extras);
            }
        });

        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Player lineStepper = new ForwardingPlayer(player) {
            @Override public void seekForward() { jump(1); }
            @Override public void seekBack() { jump(-1); }
            @Override public void seekToNext() { jump(1); }
            @Override public void seekToPrevious() { jump(-1); }
            @Override public Player.Commands getAvailableCommands() {
                return super.getAvailableCommands().buildUpon()
                        .addAll(Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS).build();
            }
            @Override public boolean isCommandAvailable(int command) { return getAvailableCommands().contains(command); }
        };
        session = new MediaSession.Builder(this, lineStepper)
                .setSessionActivity(contentIntent)
                .setCallback(new MediaSession.Callback() {
                    @Override
                    public ListenableFuture<List<MediaItem>> onAddMediaItems(
                            MediaSession mediaSession, MediaSession.ControllerInfo controller,
                            List<MediaItem> mediaItems) {
                        return Futures.immediateFuture(ImmutableList.copyOf(mediaItems));
                    }
                })
                .build();
    }

    @Nullable
    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        // Swiping the app away must not stop audio that is playing.
        if (player == null || !player.getPlayWhenReady() || player.getMediaItemCount() == 0) {
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        if (session != null) {
            session.release();
            session = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
