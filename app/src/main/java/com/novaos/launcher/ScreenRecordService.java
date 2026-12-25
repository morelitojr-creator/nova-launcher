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
    private static volatile long pausedAccumMs;
    private static volatile long pauseStartMs;
    public static final String ACTION_TOGGLE_PAUSE = "com.novaos.launcher.action.PAUSE_RECORD";

    static boolean isRecording() { return recording; }

    static int audioMode() { return activeAudio; }

    static boolean isPaused() { return paused; }

    /** Recorded time (paused stretches excluded) as m:ss; empty when not recording. */
    static String elapsedLabel() {
        if (!recording) return "";
        long now = SystemClock.elapsedRealtime();
        long ms = now - startedAtMs - pausedAccumMs - (paused ? now - pauseStartMs : 0L);
        long seconds = Math.max(0L, ms / 1000L);
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    /** Pauses or resumes a running recording. */
    static void togglePause(Context context) {
        try {
            context.startService(new Intent(context, ScreenRecordService.class)
                    .setAction(ACTION_TOGGLE_PAUSE));
        } catch (RuntimeException ignored) { }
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
        if (ACTION_TOGGLE_PAUSE.equals(intent.getAction())) {
            if (recording && !stopping) setPaused(!paused);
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
        paused = false;
        pausedAccumMs = 0L;
        pauseStartMs = 0L;
        shiftUs = 0L;
        baseUs = -1L;
        lastAdjUs = -1L;
        resyncPending = false;
        stopping = false;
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
        Throwable failure = null;
        boolean started = false;
        // Try the native size first, then a smaller aligned size without audio.
        for (int attempt = 0; attempt < 3 && !started; attempt++) {
            try {
                if (attempt > 0) {
                    discardOutput();
                    MediaProjection keep = projection;
                    projection = null;
                    releaseAll();
                    projection = keep;
                    audioWanted = AUDIO_NONE;
                    activeAudio = AUDIO_NONE;
                }
                startRecording(attempt);
                started = true;
            } catch (Exception | LinkageError ex) {
                failure = ex;
            }
        }
        if (!started) {
            final String why = failure == null ? "unknown"
                    : failure.getClass().getSimpleName()
                            + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
            cleanupAfterFailure();
            toastError("Recording failed: " + why);
            stopSelf();
            return START_NOT_STICKY;
        }
        RecordIsland.show(this);
        handler.post(ticker);
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        RecordIsland.hide();
        touchesOff();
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

    private boolean touchesForced;

    /** Shows system touch dots (taps, holds, swipe trail) so they appear in the recording. */
    private void touchesOn() {
        if (touchesForced || !NovaShizuku.canUse()) return;
        touchesForced = true;
        final android.content.SharedPreferences sp = getSharedPreferences("nova_rec", MODE_PRIVATE);
        NovaShizuku.exec(this, "settings get system show_touches", (ok, out) -> {
            String prev = out == null ? "0" : out.trim();
            if (!sp.contains("prev_touches")) sp.edit().putString("prev_touches", "1".equals(prev) ? "1" : "0").apply();
            NovaShizuku.exec(this, "settings put system show_touches 1", null);
        });
    }

    private void touchesOff() {
        final android.content.SharedPreferences sp = getSharedPreferences("nova_rec", MODE_PRIVATE);
        if (!sp.contains("prev_touches")) { touchesForced = false; return; }
        String prev = sp.getString("prev_touches", "0");
        sp.edit().remove("prev_touches").apply();
        touchesForced = false;
        NovaShizuku.exec(this, "settings put system show_touches " + prev, null);
    }

    private void startRecording(int attempt) throws Exception {
        touchesOn();
        WindowManager windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics metrics = new DisplayMetrics();
        if (windows == null || windows.getDefaultDisplay() == null) throw new IllegalStateException();
        windows.getDefaultDisplay().getRealMetrics(metrics);
        // Hardware AVC encoders are happiest with 16-aligned sizes; the last attempt also
        // caps the long side so weak encoders can cope.
        int w = metrics.widthPixels;
        int h = metrics.heightPixels;
        if (attempt >= 2) {
            float scale = Math.min(1f, 1280f / Math.max(w, h));
            w = Math.round(w * scale);
            h = Math.round(h * scale);
        }
        width = Math.max(16, w & ~15);
        height = Math.max(16, h & ~15);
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
            muxerPfd = getContentResolver().openFileDescriptor(outputUri, "rw");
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

    private volatile long shiftUs;
    private volatile long baseUs = -1L;
    private volatile long lastAdjUs = -1L;
    private volatile boolean resyncPending;

    private void videoLoop() {
        try {
            videoLoopInner();
        } catch (Throwable t) {
            failFromThread(t);
        }
    }

    private void videoLoopInner() {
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
                    && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                if (paused) {
                    resyncPending = true;
                } else {
                    long pts = info.presentationTimeUs;
                    if (baseUs < 0) baseUs = pts;
                    if (resyncPending) {
                        shiftUs = (pts - baseUs) - (lastAdjUs + 33_000L);
                        resyncPending = false;
                    }
                    long adj = pts - baseUs - shiftUs;
                    if (adj <= lastAdjUs) adj = lastAdjUs + 1;
                    lastAdjUs = adj;
                    info.presentationTimeUs = adj;
                    synchronized (muxerLock) {
                        if (muxerStarted) {
                            buffer.position(info.offset);
                            buffer.limit(info.offset + info.size);
                            muxer.writeSampleData(videoTrack, buffer, info);
                        }
                    }
                }
            }
            boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            try { videoEncoder.releaseOutputBuffer(index, false); } catch (IllegalStateException ignored) { }
            if (eos) end = true;
        }
    }

    private void audioLoop() {
        try {
            audioLoopInner();
        } catch (Throwable t) {
            failFromThread(t);
        }
    }

    private void audioLoopInner() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] pcm = new byte[4096];
        long samples = 0;
        boolean inputDone = false;
        boolean outputDone = false;
        try { audioRecord.startRecording(); } catch (IllegalStateException ex) { return; }
        while (!outputDone) {
            if (!inputDone) {
                try {
                    int read = stopping ? 0 : audioRecord.read(pcm, 0, pcm.length);
                    if (read > 0 && paused) {
                        // Paused: keep draining the mic but record nothing.
                    } else if (read > 0) {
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

    private void setPaused(boolean pause) {
        if (pause == paused) return;
        long now = SystemClock.elapsedRealtime();
        if (pause) {
            pauseStartMs = now;
            paused = true;
        } else {
            pausedAccumMs += now - pauseStartMs;
            paused = false;
        }
        postNotification();
        notifyIsland();
    }

    private void failFromThread(final Throwable t) {
        if (stopping) return;
        handler.post(() -> {
            toastError("Recording stopped: " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : ": " + t.getMessage()));
            stopRecording();
        });
    }

    private void toastError(final String message) {
        handler.post(() -> {
            try {
                android.widget.Toast.makeText(getApplicationContext(), message,
                        android.widget.Toast.LENGTH_LONG).show();
            } catch (RuntimeException ignored) { }
        });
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
        touchesOff();
        notifyIsland();
        handler.removeCallbacksAndMessages(null);
        handler.post(() -> {
            RecordIsland.hide();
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
        touchesOff();
        stopForeground(true);
        stopSelf();
    }

    /** Removes the half-written file of a failed start attempt. */
    private void discardOutput() {
        try {
            if (outputUri != null) getContentResolver().delete(outputUri, null, null);
            else if (outputFile != null) outputFile.delete();
        } catch (RuntimeException ignored) { }
    }

    private void cleanupAfterFailure() {
        discardOutput();
        RecordIsland.hide();
        if (projection != null) {
            try { projection.stop(); } catch (RuntimeException ignored) { }
            projection = null;
        }
        releaseAll();
        recording = false;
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
                .setContentTitle("Screen recording")
                .setContentText((paused ? "Paused · " : "") + elapsedLabel() + " · "
                        + audioLabel(activeAudio))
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
