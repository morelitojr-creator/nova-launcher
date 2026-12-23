package com.novaos.launcher;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.view.WindowManager;

import java.io.File;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Screen recording with an optional audio source: microphone, captured phone
 * playback (AudioPlaybackCapture) or no audio. Video and audio are encoded with
 * MediaCodec and muxed into one MP4. Started from a Quick Controls tile after the
 * system projection consent; stopped from the Dynamic Island, the notification or
 * the same tile.
 */
public final class ScreenRecordService extends Service {
    public static final String ACTION_START = "com.novaos.launcher.action.START_RECORD";
    public static final String ACTION_STOP = "com.novaos.launcher.action.STOP_RECORD";
    public static final String ACTION_PAUSE_TOGGLE = "com.novaos.launcher.action.PAUSE_RECORD";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String EXTRA_AUDIO = "audio";

    public static final int AUDIO_NONE = 0;
    public static final int AUDIO_MIC = 1;
    public static final int AUDIO_PHONE = 2;

    private static final String CHANNEL = "nova_screen_record";
    private static final int NOTIFICATION_ID = 4714;
    private static final int VIDEO_BIT_RATE = 6_000_000;
    private static final int FRAME_RATE = 30;
    private static final int AUDIO_SAMPLE_RATE = 44100;
    private static final int AUDIO_BIT_RATE = 96000;

    private static volatile boolean recording;
    private static volatile long startedAtMs;
    private static volatile int activeAudio = AUDIO_NONE;
    private static volatile boolean paused;

    static boolean isRecording() { return recording; }

    static boolean isPaused() { return paused; }

    /** Toggles pause/resume of a running recording (video frames are
     *  discarded and timestamps rebased; audio is drained/discarded). */
    static void togglePause(Context context) {
        try {
            context.startService(new Intent(context, ScreenRecordService.class)
                    .setAction(ACTION_PAUSE_TOGGLE));
        } catch (RuntimeException ignored) { }
    }

    static int audioMode() { return activeAudio; }

    /** Elapsed recording time as m:ss; empty when not recording. */
    static String elapsedLabel() {
        if (!recording) return "";
        long seconds = Math.max(0L, (SystemClock.elapsedRealtime() - startedAtMs) / 1000L);
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    static String audioLabel(int mode) {
        switch (mode) {
            case AUDIO_MIC: return "Mic";
            case AUDIO_PHONE: return "Phone audio";
            default: return "No audio";
        }
    }

    /** Asks a running recording to stop and save. */
    static void stop(Context context) {
        try {
            context.startService(new Intent(context, ScreenRecordService.class)
                    .setAction(ACTION_STOP));
        } catch (RuntimeException ignored) { }
    }

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private Surface inputSurface;
    private MediaCodec videoEncoder;
    private MediaCodec audioEncoder;
    private AudioRecord audioRecord;
    private MediaMuxer muxer;
    private ParcelFileDescriptor muxerPfd;
    private RecordPillOverlay recordPill;
    private long timestampOffsetUs;
    private long pauseStartMs;
    private Uri outputUri;
    private File outputFile;
    private Thread videoThread;
    private Thread audioThread;
    private volatile boolean stopping;
    private boolean muxerStarted;
    private int videoTrack = -1;
    private int audioTrack = -1;
    private int audioWanted = AUDIO_NONE;
    private int width;
    private int height;
    private final Object muxerLock = new Object();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!recording) return;
            postNotification();
            notifyIsland();
            if (recordPill != null) {
                recordPill.updateTimer(paused ? "Paused" : elapsedLabel());
            }
            handler.postDelayed(this, 1000L);
        }
    };

    /** Tells both island hosts to re-render (elapsed time, stop button). */
    private void notifyIsland() {
        try {
            sendBroadcast(new Intent(DynamicIslandService.ACTION_UPDATED)
                    .setPackage(getPackageName()));
        } catch (RuntimeException ignored) { }
    }

    private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
        @Override public void onStop() {
            stopRecording();
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "Screen recording",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            channel.enableLights(false);
            channel.enableVibration(false);
            channel.setSound(null, null);
            manager.createNotificationChannel(channel);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        if (ACTION_STOP.equals(intent.getAction())) {
            if (recording) stopRecording();
            else stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE_TOGGLE.equals(intent.getAction())) {
            if (recording) togglePauseInternal();
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(intent.getAction())) return START_NOT_STICKY;
        if (recording || projection != null) return START_NOT_STICKY;

        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        Intent resultData = intent.getParcelableExtra(EXTRA_RESULT_DATA);
        audioWanted = intent.getIntExtra(EXTRA_AUDIO, AUDIO_NONE);
        activeAudio = audioWanted;
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        recording = true;
        startedAtMs = SystemClock.elapsedRealtime();
        startForegroundCompat(buildNotification());
        notifyIsland();

        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        projection = manager == null ? null : manager.getMediaProjection(resultCode, resultData);
        if (projection == null) {
            finishWithoutProjection();
            return START_NOT_STICKY;
        }
        projection.registerCallback(projectionCallback, handler);
        try {
            startRecording();
        } catch (Exception | LinkageError ex) {
            audioWanted = AUDIO_NONE;
            activeAudio = AUDIO_NONE;
            cleanupAfterFailure();
            stopSelf();
            return START_NOT_STICKY;
        }
        recordPill = new RecordPillOverlay();
        recordPill.show(this, IslandOverlayService.recordPillAnchor());
        handler.post(ticker);
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        releaseAll();
        super.onDestroy();
    }

    private void startForegroundCompat(Notification notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (RuntimeException ignored) { }
    }

    private void togglePauseInternal() {
        if (!recording) return;
        if (!paused) {
            paused = true;
            pauseStartMs = SystemClock.elapsedRealtime();
        } else {
            long heldMs = Math.max(0L, SystemClock.elapsedRealtime() - pauseStartMs);
            timestampOffsetUs += heldMs * 1000L;
            startedAtMs += heldMs;
            paused = false;
        }
        notifyIsland();
        postNotification();
        if (recordPill != null) {
            recordPill.refreshActions();
            recordPill.updateTimer(paused ? "Paused" : elapsedLabel());
        }
    }

    private void startRecording() throws Exception {
        WindowManager windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics metrics = new DisplayMetrics();
        if (windows == null || windows.getDefaultDisplay() == null) throw new IllegalStateException();
        windows.getDefaultDisplay().getRealMetrics(metrics);
        width = Math.max(2, metrics.widthPixels & ~1);
        height = Math.max(2, metrics.heightPixels & ~1);
        int density = metrics.densityDpi;

        MediaFormat videoFormat = MediaFormat.createVideoFormat("video/avc", width, height);
        videoFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        videoFormat.setInteger(MediaFormat.KEY_BIT_RATE, VIDEO_BIT_RATE);
        videoFormat.setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE);
        videoFormat.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        videoEncoder = MediaCodec.createEncoderByType("video/avc");
        videoEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        inputSurface = videoEncoder.createInputSurface();
        videoEncoder.start();

        virtualDisplay = projection.createVirtualDisplay("NOVA Screen Record",
                width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                inputSurface, null, null);

        if (audioWanted != AUDIO_NONE) {
            try {
                startAudio();
            } catch (Exception | LinkageError ignored) {
                // Honest fallback: keep the video, drop the audio, and say so.
                audioWanted = AUDIO_NONE;
                activeAudio = AUDIO_NONE;
                releaseAudio();
            }
        }

        openOutput();
        muxer = new MediaMuxer(muxerPfd.getFileDescriptor(),
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

        videoThread = new Thread(this::videoLoop, "nova-record-video");
        videoThread.start();
        if (audioRecord != null) {
            audioThread = new Thread(this::audioLoop, "nova-record-audio");
            audioThread.start();
        }
        postNotification();
    }

    private void startAudio() throws Exception {
        MediaFormat format = MediaFormat.createAudioFormat("audio/mp4a-latm",
                AUDIO_SAMPLE_RATE, 1);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BIT_RATE);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        audioEncoder = MediaCodec.createEncoderByType("audio/mp4a-latm");
        audioEncoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        audioEncoder.start();

        int minBuffer = AudioRecord.getMinBufferSize(AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) minBuffer = 4096;
        AudioFormat audioFormat = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(AUDIO_SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build();
        AudioRecord.Builder builder = new AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(Math.max(minBuffer * 2, 8192));
        if (audioWanted == AUDIO_MIC) {
            builder.setAudioSource(MediaRecorder.AudioSource.MIC);
        } else if (Build.VERSION.SDK_INT >= 29) {
            AudioPlaybackCaptureConfiguration capture =
                    new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build();
            builder.setAudioPlaybackCaptureConfig(capture);
        } else {
            throw new IllegalStateException();
        }
        audioRecord = builder.build();
        if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IllegalStateException();
        }
    }

    private void openOutput() throws Exception {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String name = "NOVA-record-" + stamp + ".mp4";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/NOVA");
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
            outputUri = getContentResolver().insert(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (outputUri == null) throw new IllegalStateException();
            muxerPfd = getContentResolver().openFileDescriptor(outputUri, "w");
            if (muxerPfd == null) throw new IllegalStateException();
        } else {
            File dir = getExternalFilesDir("Movies");
            if (dir == null) dir = getFilesDir();
            outputFile = new File(dir, name);
            muxerPfd = ParcelFileDescriptor.open(outputFile,
                    ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_READ_WRITE
                            | ParcelFileDescriptor.MODE_TRUNCATE);
        }
    }

    private void videoLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean end = false;
        while (!end) {
            int index;
            try {
                index = videoEncoder.dequeueOutputBuffer(info, 10000);
            } catch (IllegalStateException ex) {
                break;
            }
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) continue;
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (muxerLock) {
                    if (videoTrack < 0) {
                        videoTrack = muxer.addTrack(videoEncoder.getOutputFormat());
                        maybeStartMuxer();
                    }
                }
                continue;
            }
            if (index < 0) continue;
            ByteBuffer buffer = videoEncoder.getOutputBuffer(index);
            if (buffer != null && info.size > 0
                    && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && !paused) {
                synchronized (muxerLock) {
                    if (muxerStarted) {
                        buffer.position(info.offset);
                        buffer.limit(info.offset + info.size);
                        long savedPts = info.presentationTimeUs;
                        info.presentationTimeUs = Math.max(0L, savedPts - timestampOffsetUs);
                        muxer.writeSampleData(videoTrack, buffer, info);
                        info.presentationTimeUs = savedPts;
                    }
                }
            }
            boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            try { videoEncoder.releaseOutputBuffer(index, false); } catch (IllegalStateException ignored) { }
            if (eos) end = true;
        }
    }

    private void audioLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] pcm = new byte[4096];
        long samples = 0;
        boolean inputDone = false;
        boolean outputDone = false;
        try { audioRecord.startRecording(); } catch (IllegalStateException ex) { return; }
        while (!outputDone) {
            if (!inputDone) {
                try {
                    if (paused && !stopping) {
                        // Drain and discard while paused: capture keeps flowing
                        // (no overflow), nothing queued, sample timeline frozen.
                        audioRecord.read(pcm, 0, pcm.length);
                    } else {
                    int read = stopping ? 0 : audioRecord.read(pcm, 0, pcm.length);
                    if (read > 0) {
                        int index = audioEncoder.dequeueInputBuffer(10000);
                        if (index >= 0) {
                            ByteBuffer input = audioEncoder.getInputBuffer(index);
                            if (input != null) {
                                input.clear();
                                input.put(pcm, 0, read);
                                audioEncoder.queueInputBuffer(index, 0, read,
                                        pcmTimeUs(samples), 0);
                                samples += read / 2;
                            }
                        }
                    } else if (read < 0 || stopping) {
                        int index = audioEncoder.dequeueInputBuffer(10000);
                        if (index >= 0) {
                            audioEncoder.queueInputBuffer(index, 0, 0, pcmTimeUs(samples),
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        }
                    }
                    }
                } catch (IllegalStateException ex) {
                    inputDone = true;
                }
            }
            int index;
            try {
                index = audioEncoder.dequeueOutputBuffer(info, 10000);
            } catch (IllegalStateException ex) {
                break;
            }
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) continue;
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (muxerLock) {
                    if (audioTrack < 0) {
                        audioTrack = muxer.addTrack(audioEncoder.getOutputFormat());
                        maybeStartMuxer();
                    }
                }
                continue;
            }
            if (index < 0) continue;
            ByteBuffer buffer = audioEncoder.getOutputBuffer(index);
            if (buffer != null && info.size > 0
                    && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                synchronized (muxerLock) {
                    if (muxerStarted) {
                        buffer.position(info.offset);
                        buffer.limit(info.offset + info.size);
                        muxer.writeSampleData(audioTrack, buffer, info);
                    }
                }
            }
            boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            try { audioEncoder.releaseOutputBuffer(index, false); } catch (IllegalStateException ignored) { }
            if (eos) outputDone = true;
        }
        // If the audio track never produced a format, let the video muxer start anyway.
        synchronized (muxerLock) {
            if (audioTrack < 0) {
                audioWanted = AUDIO_NONE;
                maybeStartMuxer();
            }
        }
    }

    private static long pcmTimeUs(long samples) {
        return samples * 1_000_000L / AUDIO_SAMPLE_RATE;
    }

    /** Starts the muxer only once every wanted track has its format. */
    private void maybeStartMuxer() {
        boolean audioExpected = audioWanted != AUDIO_NONE && audioEncoder != null;
        if (!muxerStarted && videoTrack >= 0 && (!audioExpected || audioTrack >= 0)) {
            try {
                muxer.start();
                muxerStarted = true;
            } catch (RuntimeException ignored) { }
        }
    }

    private void stopRecording() {
        if (stopping) return;
        stopping = true;
        if (recordPill != null) { recordPill.hide(); recordPill = null; }
        paused = false;
        new Thread(this::finishRecording, "nova-record-finish").start();
    }

    private void finishRecording() {
        final Uri recordedUri = outputUri;
        final File recordedFile = outputFile;
        if (virtualDisplay != null) {
            try { virtualDisplay.release(); } catch (RuntimeException ignored) { }
            virtualDisplay = null;
        }
        if (audioRecord != null) {
            try { audioRecord.stop(); } catch (RuntimeException ignored) { }
        }
        if (videoEncoder != null) {
            try { videoEncoder.signalEndOfInputStream(); } catch (RuntimeException ignored) { }
        }
        join(videoThread);
        join(audioThread);
        boolean hadTracks;
        synchronized (muxerLock) {
            hadTracks = muxerStarted;
            try {
                if (muxerStarted && muxer != null) muxer.stop();
            } catch (RuntimeException ignored) { }
        }
        releaseAll();
        if (recordedUri != null) {
            if (hadTracks) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.IS_PENDING, 0);
                try { getContentResolver().update(recordedUri, values, null, null); }
                catch (RuntimeException ignored) { }
            } else {
                try { getContentResolver().delete(recordedUri, null, null); }
                catch (RuntimeException ignored) { }
            }
        } else if (recordedFile != null && !hadTracks) {
            //noinspection ResultOfMethodCallIgnored
            recordedFile.delete();
        }
        recording = false;
        paused = false;
        timestampOffsetUs = 0;
        notifyIsland();
        handler.removeCallbacksAndMessages(null);
        handler.post(() -> {
            stopForeground(true);
            stopSelf();
        });
    }

    private static void join(Thread thread) {
        if (thread == null) return;
        try { thread.join(3000L); } catch (InterruptedException ignored) { }
    }

    private void finishWithoutProjection() {
        recording = false;
        stopForeground(true);
        stopSelf();
    }

    private void cleanupAfterFailure() {
        if (projection != null) {
            try { projection.stop(); } catch (RuntimeException ignored) { }
            projection = null;
        }
        if (recordPill != null) { recordPill.hide(); recordPill = null; }
        releaseAll();
        recording = false;
        paused = false;
        notifyIsland();
        handler.removeCallbacksAndMessages(null);
        stopForeground(true);
    }

    private void releaseAudio() {
        if (audioRecord != null) {
            try { audioRecord.release(); } catch (RuntimeException ignored) { }
            audioRecord = null;
        }
        if (audioEncoder != null) {
            try { audioEncoder.stop(); } catch (RuntimeException ignored) { }
            try { audioEncoder.release(); } catch (RuntimeException ignored) { }
            audioEncoder = null;
        }
    }

    private void releaseAll() {
        releaseAudio();
        if (virtualDisplay != null) {
            try { virtualDisplay.release(); } catch (RuntimeException ignored) { }
            virtualDisplay = null;
        }
        if (inputSurface != null) {
            try { inputSurface.release(); } catch (RuntimeException ignored) { }
            inputSurface = null;
        }
        if (videoEncoder != null) {
            try { videoEncoder.stop(); } catch (RuntimeException ignored) { }
            try { videoEncoder.release(); } catch (RuntimeException ignored) { }
            videoEncoder = null;
        }
        synchronized (muxerLock) {
            if (muxer != null) {
                try { muxer.release(); } catch (RuntimeException ignored) { }
                muxer = null;
            }
            muxerStarted = false;
            videoTrack = -1;
            audioTrack = -1;
        }
        if (muxerPfd != null) {
            try { muxerPfd.close(); } catch (RuntimeException | java.io.IOException ignored) { }
            muxerPfd = null;
        }
        if (projection != null) {
            try { projection.unregisterCallback(projectionCallback); } catch (RuntimeException ignored) { }
            try { projection.stop(); } catch (RuntimeException ignored) { }
            projection = null;
        }
        outputUri = null;
        outputFile = null;
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, LiteActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, ScreenRecordService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_record)
                .setContentTitle(paused ? "Recording paused" : "Screen recording")
                .setContentText(paused ? "Paused · " + audioLabel(activeAudio)
                        : elapsedLabel() + " · " + audioLabel(activeAudio))
                .setContentIntent(openPi)
                .setOngoing(true)
                .setShowWhen(false)
                .setPriority(Notification.PRIORITY_LOW);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            builder.addAction(new Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_win_close),
                    "Stop", stopPi).build());
        }
        return builder.build();
    }

    private void postNotification() {
        if (!recording) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            try { manager.notify(NOTIFICATION_ID, buildNotification()); } catch (RuntimeException ignored) { }
        }
    }
}
