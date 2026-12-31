package dev.zoop.player;

import static dev.zoop.player.PlayerUiTest.*;
import static org.junit.Assert.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import androidx.media3.common.*;
import java.time.Duration;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w840dp-h390dp-land-xhdpi",shadows=PlayerUiTest.Retriever.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HoldPlaybackTest {
    static void advance(long ms){Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));}
    static Watch video(MainActivity a) {
        a.set("speed",5);
        a.playQueue(Collections.singletonList(tone(false,"Hold.mp4")),0,false);
        advance(400);
        return a.getSession();
    }
    @Test public void dragBurstAndRelease() {
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            Watch w=video(a);
            FrameLayout host=field(w,"host");
            PlaybackEngine e=field(w,"engine");
            Player p=e.getPlayer();
            List<Float> changes=new ArrayList<>();
            p.addListener(new Player.Listener(){
                @Override public void onPlaybackParametersChanged(PlaybackParameters params){
                    changes.add(params.speed);
                    assertEquals(1f,params.pitch,0f);
                }
            });
            touch(host,MotionEvent.ACTION_DOWN,450,320);
            advance(250);
            assertEquals(2f,w.getEffectiveRate(),0);
            for(int i=1;i<=6;i++)touch(host,MotionEvent.ACTION_MOVE,450+i*a.getResources().getDisplayMetrics().density*22,320);
            advance(100);
            touch(host,MotionEvent.ACTION_UP,714,320);
            System.out.println("Hold burst parameter events = "+changes);
            assertEquals(Arrays.asList(2f,2.65f,1.25f),changes);
            assertFalse(w.getWantsPlay());
            for(int i=0;i<5;i++){
                touch(host,MotionEvent.ACTION_DOWN,450,320);
                advance(230);
                assertEquals(2.65f,w.getEffectiveRate(),0);
                for(int j=0;j<100;j++)touch(host,MotionEvent.ACTION_MOVE,450+j%4,320);
                touch(host,MotionEvent.ACTION_MOVE,340,320);
                touch(host,MotionEvent.ACTION_CANCEL,340,320);
                advance(70);
                assertEquals(1.25f,w.getEffectiveRate(),0);
                assertSame(e,field(w,"engine"));
                assertFalse(w.getWantsPlay());
            }
            assertEquals(13,changes.size());
        }
    }
    static View output(FrameLayout host){
        for(int i=0;i<host.getChildCount();i++){
            View v=host.getChildAt(i);
            if((v instanceof SurfaceView||v instanceof TextureView)&&v.getVisibility()==View.VISIBLE)return v;
        }
        return null;
    }
    @Test public void directSurfaceRemainsBoundDuringHoldAndTransformsStillWork(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            Watch w=video(ctl.get());
            FrameLayout host=field(w,"host");
            View surface=output(host);
            assertTrue(surface instanceof SurfaceView);
            for(int steps:new int[]{2,4,5,6,8,10,12,16}){
                ctl.get().set("holdRate",steps);
                touch(host,MotionEvent.ACTION_DOWN,465,320);
                advance(245);
                assertEquals(steps/4f,w.getEffectiveRate(),0);
                assertSame(surface,output(host));
                w.cancelHold();
                assertEquals(1.25f,w.getEffectiveRate(),0);
                assertSame(surface,output(host));
            }
            w.command(Key.MIRROR);
            assertTrue(output(host) instanceof TextureView);
            assertEquals(-1f,output(host).getScaleX(),0);
            w.command(Key.MIRROR);
            assertSame(surface,output(host));
        }
    }
    @Test public void backgroundAudioIsIndependentOfVideoAndRespondsToRemoteButtons(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            a.set("background",false);
            a.playQueue(Arrays.asList(tone(true,"Radio.wav"),tone(true,"Encore.wav")),0,true);
            Watch w=a.getSession();
            assertTrue(w.isBackgroundActive());
            var service=Robolectric.buildService(PlaybackService.class).create();
            try{
                PlaybackService s=service.get();
                s.onStartCommand(new android.content.Intent(),0,1);
                assertTrue(w.isBackgroundActive());
                var notification=Shadows.shadowOf(s).getLastForegroundNotification();
                assertNotNull(notification);
                assertEquals(4,notification.actions.length);
                android.media.session.MediaSession session=field(s,"session");
                assertTrue(session.isActive());
                PlaybackActions actions=new PlaybackActions();
                actions.onReceive(a,new android.content.Intent("pause"));assertFalse(w.getWantsPlay());
                actions.onReceive(a,new android.content.Intent("play"));assertTrue(w.getWantsPlay());
                actions.onReceive(a,new android.content.Intent("next"));assertEquals("Encore.wav",w.getNow().getName());
                actions.onReceive(a,new android.content.Intent("previous"));assertEquals("Radio.wav",w.getNow().getName());
            }finally{service.destroy();}
        }
    }
    @Test public void audioStaysActiveWhenStoppedUnlessDisabled(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            a.playQueue(Collections.singletonList(tone(true,"Listen.wav")),0,true);
            Watch w=a.getSession();
            PlaybackEngine before=field(w,"engine");
            ctl.pause().stop();
            assertTrue(w.isBackgroundActive());
            assertTrue(w.getWantsPlay());
            ctl.restart().start().resume();
            assertSame(before,field(w,"engine"));
            a.set("audioBackground",false);
            w.settingsChanged();
            ctl.pause().stop();
            assertFalse(w.isBackgroundActive());
            assertFalse(w.getWantsPlay());
        }
    }
}
