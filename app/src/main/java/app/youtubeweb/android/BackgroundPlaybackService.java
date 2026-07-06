package app.youtubeweb.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.net.wifi.WifiManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.content.Context;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/**
 * BackgroundPlaybackService is a Foreground Service that ensures the app process 
 * remains active during background playback. It manages system media sessions, 
 * audio focus, and keeps the device's CPU/Wifi active.
 */
public class BackgroundPlaybackService extends Service {
    private static final String CHANNEL_ID = "BackgroundPlaybackChannel";
    private static final int NOTIFICATION_ID = 1;
    private static final String ACTION_MEDIA_CONTROL = "media_control";
    private static final String EXTRA_CONTROL_TYPE = "control_type";
    private static final int CONTROL_TYPE_PLAY = 1;
    private static final int CONTROL_TYPE_PAUSE = 2;
    
    private MediaSessionCompat mediaSession;        // Integration with system media controls (lock screen, etc.)
    private PowerManager.WakeLock wakeLock;         // Prevents CPU from sleeping
    private WifiManager.WifiLock wifiLock;          // Prevents Wifi from going into power-save mode
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    
    // Empty listener as we mainly want the system to know we are playing media
    private final AudioManager.OnAudioFocusChangeListener audioFocusChangeListener = focusChange -> {};
    
    private final Handler handler = new Handler(Looper.getMainLooper());
    
    /**
     * Periodic task to refresh the MediaSession state. 
     * Helps keep the foreground service and notification active.
     */
    private final Runnable heartbeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (mediaSession != null && mediaSession.isActive()) {
                PlaybackStateCompat state = new PlaybackStateCompat.Builder()
                        .setState(PlaybackStateCompat.STATE_PLAYING, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                        .setActions(PlaybackStateCompat.ACTION_PLAY | PlaybackStateCompat.ACTION_PAUSE | PlaybackStateCompat.ACTION_PLAY_PAUSE)
                        .build();
                mediaSession.setPlaybackState(state);
            }
            handler.postDelayed(this, 10000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        requestAudioFocus();

        // Acquire WakeLock to maintain playback when screen is off
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager != null) {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BlueTube::WakeLock");
            wakeLock.acquire();
        }

        // Acquire WifiLock for consistent streaming performance
        WifiManager wifiManager = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wifiManager != null) {
            wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "BlueTube::WifiLock");
            wifiLock.acquire();
        }
        
        // Initialize MediaSession for system integration
        mediaSession = new MediaSessionCompat(this, "BlueTubeSession");
        mediaSession.setActive(true);
        
        PlaybackStateCompat state = new PlaybackStateCompat.Builder()
                .setState(PlaybackStateCompat.STATE_PLAYING, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                .setActions(PlaybackStateCompat.ACTION_PLAY | PlaybackStateCompat.ACTION_PAUSE | PlaybackStateCompat.ACTION_PLAY_PAUSE)
                .build();
        mediaSession.setPlaybackState(state);
        handler.post(heartbeatRunnable);
    }

    /**
     * Requests audio focus so the system knows this app is playing media.
     */
    private void requestAudioFocus() {
        if (audioManager == null) return;

        AudioAttributes playbackAttributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(playbackAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build();
        audioManager.requestAudioFocus(audioFocusRequest);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "ACTION_STOP_SERVICE".equals(intent.getAction())) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        // Main intent to open activity when clicking the notification
        Intent notificationIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, notificationIntent, PendingIntent.FLAG_IMMUTABLE);

        // Media control intents (Play/Pause)
        Intent playIntent = new Intent(ACTION_MEDIA_CONTROL).setPackage(getPackageName()).putExtra(EXTRA_CONTROL_TYPE, CONTROL_TYPE_PLAY);
        PendingIntent playPendingIntent = PendingIntent.getBroadcast(this, 101, playIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent pauseIntent = new Intent(ACTION_MEDIA_CONTROL).setPackage(getPackageName()).putExtra(EXTRA_CONTROL_TYPE, CONTROL_TYPE_PAUSE);
        PendingIntent pausePendingIntent = PendingIntent.getBroadcast(this, 102, pauseIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        // Build the persistent notification
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("BlueTube")
                .setContentText("Background Playback Active")
                .setSmallIcon(R.mipmap.ic_launcher_main)
                .setColor(ContextCompat.getColor(this, R.color.butBlue))
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .addAction(android.R.drawable.ic_media_play, "Play", playPendingIntent)
                .addAction(android.R.drawable.ic_media_pause, "Pause", pausePendingIntent)
                .setStyle(new androidx.media.app.NotificationCompat.MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1))
                .build();

        // Start as foreground service (required for background execution)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }

        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(heartbeatRunnable);
        if (audioManager != null && audioFocusRequest != null) {
            audioManager.abandonAudioFocusRequest(audioFocusRequest);
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (wifiLock != null && wifiLock.isHeld()) {
            wifiLock.release();
        }
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
        }
        super.onDestroy();
    }

    private void createNotificationChannel() {
        NotificationChannel serviceChannel = new NotificationChannel(
                CHANNEL_ID,
                "Background Playback Channel",
                NotificationManager.IMPORTANCE_LOW
        );
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.createNotificationChannel(serviceChannel);
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
