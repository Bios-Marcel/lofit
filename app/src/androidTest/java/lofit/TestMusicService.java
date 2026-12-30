package lofit;

import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.IBinder;

// Runs in the test APK's own UID, outside the instrumented app and its Kotlin runtime.
public final class TestMusicService extends Service {
    private MediaSession session;
    private AudioTrack music;

    @Override public IBinder onBind(Intent intent) {
        session = new MediaSession(this, "Test music");
        session.setPlaybackState(new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0, 1f).build());
        session.setActive(true);
        short[] silence = new short[8000];
        music = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(silence.length * 2).build();
        music.write(silence, 0, silence.length);
        music.setLoopPoints(0, silence.length, -1);
        music.play();
        return new Binder();
    }

    @Override public void onDestroy() {
        music.release();
        session.release();
        super.onDestroy();
    }
}
