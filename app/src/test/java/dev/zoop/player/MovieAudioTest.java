package dev.zoop.player;

import static dev.zoop.player.PlayerUiTest.*;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.MediaFormat;
import android.view.MotionEvent;
import android.widget.FrameLayout;
import androidx.media3.common.*;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.AudioDeviceInfoBuilder;
import org.robolectric.shadows.ShadowAudioTrack;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w840dp-h390dp-land-xhdpi")
public class MovieAudioTest {
    @Test public void changingMovieSpeedDoesNotRetuneTheAudioCodec() {
        PlaybackEngine engine=new PlaybackEngine(RuntimeEnvironment.getApplication(),0,true);
        var player=engine.getPlayer();
        try {
            MediaCodecAudioRenderer renderer=null;
            for(int i=0;i<player.getRendererCount();i++){
                if(player.getRenderer(i) instanceof MediaCodecAudioRenderer audio)renderer=audio;
            }
            assertNotNull(renderer);
            assertTrue(field(renderer,"audioSink") instanceof MovieAudioSink);
            Format f=new Format.Builder().setSampleMimeType(MimeTypes.AUDIO_E_AC3).setChannelCount(6).setSampleRate(48000).build();
            for(float speed:new float[]{1f,2f,3.5f,1f}){
                float operatingRate=ReflectionHelpers.callInstanceMethod(renderer,"getCodecOperatingRateV23",
                    from(float.class,speed),from(Format.class,f),from(Format[].class,new Format[]{f}));
                MediaFormat codec=ReflectionHelpers.callInstanceMethod(renderer,"getMediaFormat",
                    from(Format.class,f),from(String.class,f.sampleMimeType),from(int.class,8192),from(float.class,operatingRate));
                assertFalse(codec.containsKey(MediaFormat.KEY_OPERATING_RATE));
                assertEquals(6,codec.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                assertEquals(2,codec.getInteger(MediaFormat.KEY_MAX_OUTPUT_CHANNEL_COUNT));
            }
        } finally {player.release();}
    }

    private static AudioSink sink(PlaybackEngine engine) {
        return ReflectionHelpers.callInstanceMethod(field(engine,"renderers"),"buildAudioSink",
            from(Context.class,RuntimeEnvironment.getApplication()),from(boolean.class,false),from(boolean.class,false));
    }

    private static void route(int type) {
        ShadowAudioTrack.setRoutedDevice(AudioDeviceInfoBuilder.newBuilder().setType(type).build());
    }

    @Test public void speakerToBluetoothDuringSpeedChanges() throws Exception {
        checkOutput(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,6);
    }

    @Test public void bluetoothAtStartThenLeHeadset() throws Exception {
        checkOutput(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,AudioDeviceInfo.TYPE_BLE_HEADSET,8);
    }

    @Test public void surroundAtAllSpeedsOnSpeaker() throws Exception {
        checkOutput(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,0,6);
    }

    @Test public void stereoAtAllSpeedsOnSpeaker() throws Exception {
        checkOutput(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,0,2);
    }

    @Test public void neverBypassTheMovieDecoder() {
        PlaybackEngine engine=new PlaybackEngine(RuntimeEnvironment.getApplication(),0,true);
        AudioSink out=sink(engine);
        try {
            for(String mime:new String[]{MimeTypes.AUDIO_E_AC3,MimeTypes.AUDIO_E_AC3_JOC,
                MimeTypes.AUDIO_AC3,MimeTypes.AUDIO_DTS,MimeTypes.AUDIO_AAC}){
                Format encoded=new Format.Builder().setSampleMimeType(mime).setChannelCount(6).setSampleRate(48000).build();
                assertFalse(mime,out.supportsFormat(encoded));
                assertEquals(mime,AudioSink.SINK_FORMAT_UNSUPPORTED,out.getFormatSupport(encoded));
                assertFalse(mime,out.getFormatOffloadSupport(encoded).isFormatSupported);
            }
        } finally {
            out.release();engine.getPlayer().release();
        }
    }

    // Exercise the real Media3 sink, including its Sonic drain/restart at each speed change.
    // Only the centre carries sound in surround. Truncating to the first two channels fails.
    private void checkOutput(int firstDevice,int nextDevice,int channels) throws Exception {
        route(firstDevice);
        PlaybackEngine engine=new PlaybackEngine(RuntimeEnvironment.getApplication(),0,true);
        AudioSink out=sink(engine);
        int[] frames={0},audible={0,0};
        ShadowAudioTrack.OnAudioDataWrittenListener listener=(track,data,format)->{
            assertEquals(AudioFormat.ENCODING_PCM_16BIT,format.getEncoding());
            assertEquals(2,format.getChannelCount());
            ByteBuffer samples=ByteBuffer.wrap(data).order(ByteOrder.nativeOrder());
            while(samples.remaining()>=4){
                for(int ch=0;ch<2;ch++)if(Math.abs((int)samples.getShort())>100)audible[ch]++;
                frames[0]++;
            }
        };
        ShadowAudioTrack.addAudioDataListener(listener);
        try {
            Format pcm=new Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setSampleRate(48000).setChannelCount(channels).setPcmEncoding(C.ENCODING_PCM_16BIT).build();
            out.configure(new AudioSink.AudioSinkConfig.Builder(pcm).build());
            out.play();
            int offset=0;
            for(float rate:new float[]{1f,1.5f,2f,3f,4f,1f}) {
                if(rate==1.5f&&nextDevice!=0)route(nextDevice);
                out.setPlaybackParameters(new PlaybackParameters(rate,1f));
                int start=frames[0],left=audible[0],right=audible[1];
                for(int chunk=0;chunk<50;chunk++){
                    ByteBuffer b=ByteBuffer.allocateDirect(960*2*channels).order(ByteOrder.nativeOrder());
                    for(int i=0;i<960;i++){
                        short tone=(short)(12000*Math.sin(2*Math.PI*440*(offset+i)/48000));
                        if(channels==2)b.putShort(i*4,tone).putShort(i*4+2,tone);
                        else b.putShort((i*channels+2)*2,tone);
                    }
                    for(int retries=0;!out.handleBuffer(b,offset*1000000L/48000,1);retries++){
                        assertTrue("Audio output stalled",retries<200);
                        HoldPlaybackTest.advance(5);
                    }
                    offset+=960;
                }
                int written=frames[0]-start;
                assertEquals("Frames at "+rate+"x",48000/rate,written,3200);
                assertTrue("Lost dialogue at "+rate+"x",audible[0]-left>written/2&&audible[1]-right>written/2);
            }
        } finally {
            ShadowAudioTrack.removeAudioDataListener(listener);
            out.release();
            engine.getPlayer().release();
            ShadowAudioTrack.setRoutedDevice(null);
        }
    }

    @Test public void firstHoldLeavesTunnelingOffForRestOfMovie() {
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            a.set("speed",4);a.set("holdRate",8);a.set("tunneling",true);
            a.playQueue(Collections.singletonList(tone(false,"Speed.mp4")),0,false);
            HoldPlaybackTest.advance(400);
            Watch w=a.getSession();
            PlaybackEngine engine=field(w,"engine");
            androidx.media3.exoplayer.trackselection.DefaultTrackSelector selector=field(engine,"selector");
            assertTrue(selector.getParameters().tunnelingEnabled);
            FrameLayout host=field(w,"host");
            touch(host,MotionEvent.ACTION_DOWN,450,320);
            HoldPlaybackTest.advance(250);
            assertEquals(2f,w.getEffectiveRate(),0);
            assertFalse(selector.getParameters().tunnelingEnabled);
            touch(host,MotionEvent.ACTION_UP,450,320);
            assertEquals(1f,w.getEffectiveRate(),0);
            assertFalse(selector.getParameters().tunnelingEnabled);
            assertTrue(a.getPrefs().getBoolean("tunneling",false));
        }
    }
}
