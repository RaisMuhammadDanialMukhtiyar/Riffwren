package dev.zoop.player;

import android.graphics.Color;
import android.net.Uri;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.widget.TextView;
import androidx.media3.common.Player;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import java.io.File;
import java.util.List;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static dev.zoop.player.PlayerUiTest.*;
import static dev.zoop.player.MusicTest.advance;
import static dev.zoop.player.MusicTest.choose;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w840dp-h390dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CaptionPlaybackTest {
    private Watch open(MainActivity a){
        a.set("reduceMotion",true);a.set("autoSubs",false);a.set("captionSystem",false);
        a.playQueue(List.of(tone(false,"Movie.mp4")),0,false);
        advance(300);
        return a.getSession();
    }
    private void show(Watch w){
        var line=new SpannableString("An embedded line");
        line.setSpan(new ForegroundColorSpan(Color.RED),0,line.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        w.onCues(new CueGroup(List.of(new Cue.Builder().setText(line).build()),0));advance(100);
    }
    private View sheet(MainActivity a){return a.getDialog().getWindow().getDecorView();}
    private TextView label(Watch w){return ReflectionHelpers.callInstanceMethod(w,"getCaption");}
    @Test public void explicitColourOverridesCurrentFileStyleEvenWhilePaused(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            var a=ctl.get();var w=open(a);a.set("embeddedStyles",true);show(w);
            w.command(Key.SUB);choose(sheet(a),"Subtitle appearance");choose(sheet(a),"Text colour");
            choose(sheet(a),"Mint");advance(100);
            var text=label(w);
            assertEquals(0xff82f5d1,text.getCurrentTextColor());
            assertEquals("An embedded line",text.getText().toString());
            assertEquals("File colour still covers the chosen colour",0,((Spanned)text.getText()).getSpans(0,5,ForegroundColorSpan.class).length);
        }
    }
    @Test public void placeCaptionsWithoutHavingToHitATransientLine()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            var a=ctl.get();var w=open(a);
            w.command(Key.SUB);choose(sheet(a),"Subtitle appearance");choose(sheet(a),"Move subtitles");
            advance(300);
            View host=field(w,"host");
            swipe(host,720,450,720,235);advance(120);
            show(w);
            int[] screen=new int[2];label(w).getLocationOnScreen(screen);
            assertEquals(235,screen[1]+label(w).getHeight()/2,15);
            assertEquals(0,w.getPosition());
            shot(a.getRoot(),"010-subtitle");
        }
    }
    private void pinch(View v,int action,float x,float y,float span){
        var p=new MotionEvent.PointerProperties[2];var c=new MotionEvent.PointerCoords[2];
        for(int i=0;i<2;i++){
            p[i]=new MotionEvent.PointerProperties();p[i].id=i;p[i].toolType=MotionEvent.TOOL_TYPE_FINGER;
            c[i]=new MotionEvent.PointerCoords();c[i].x=x+(i==0?0:span);c[i].y=y;c[i].pressure=1;
        }
        long t=android.os.SystemClock.uptimeMillis();
        var e=MotionEvent.obtain(t,t,action,2,p,c,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
        try{v.dispatchTouchEvent(e);}finally{e.recycle();}
    }
    @Test public void pinchOnCueResizesTextWithoutZoomingMovie(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            var a=ctl.get();var w=open(a);show(w);
            View host=field(w,"host");((ControlDeck)field(w,"deck")).hide();advance(300);
            int[] loc=new int[2];label(w).getLocationOnScreen(loc);
            float x=loc[0]+20,y=loc[1]+label(w).getHeight()/2f,initial=label(w).getTextSize();
            touch(host,MotionEvent.ACTION_DOWN,x,y);
            pinch(host,MotionEvent.ACTION_POINTER_DOWN|256,x,y,100);
            pinch(host,MotionEvent.ACTION_MOVE,x,y,150);
            pinch(host,MotionEvent.ACTION_POINTER_UP|256,x,y,150);
            touch(host,MotionEvent.ACTION_UP,x,y);advance(120);
            assertEquals(27,a.getPrefs().getInt("fontSize",18));
            assertEquals(initial*1.5f,label(w).getTextSize(),2);
            assertEquals(1f,(float)field(w,"zoom"),0f);
        }
    }
    @Test public void externalSubtitleDoesNotReopenOrResumeMovie()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            var a=ctl.get();var w=open(a);
            PlaybackEngine engine=field(w,"engine");var player=engine.getPlayer();
            for(int i=0;i<400&&player.getPlaybackState()!=Player.STATE_READY;i++){advance(20);Thread.sleep(5);}
            assertEquals(Player.STATE_READY,player.getPlaybackState());
            File file=new File(a.getCacheDir(),"test.srt");
            java.nio.file.Files.write(file.toPath(),"1\n00:00:00,000 --> 00:00:06,000\nOpening\n\n2\n00:00:10,000 --> 00:00:16,000\nSecond\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            int[] resets={0};
            player.addListener(new Player.Listener(){
                public void onPlaybackStateChanged(int state){if(state==Player.STATE_BUFFERING)resets[0]++;}
                public void onMediaItemTransition(androidx.media3.common.MediaItem item,int reason){resets[0]++;}
            });
            w.attach(Uri.fromFile(file),true,CaptionType.SRT);
            for(int i=0;i<250&&label(w).getText().length()==0&&resets[0]==0;i++){advance(15);Thread.sleep(5);}
            assertEquals("Reloaded media to add subtitles",0,resets[0]);
            assertFalse(w.getWantsPlay());
            assertEquals("Opening",label(w).getText().toString());
            w.seek(12000);advance(100);
            assertEquals("Second",label(w).getText().toString());
            w.command(Key.SUB);choose(sheet(a),"Off");advance(100);
            assertEquals("",label(w).getText().toString());
        }
    }
}
