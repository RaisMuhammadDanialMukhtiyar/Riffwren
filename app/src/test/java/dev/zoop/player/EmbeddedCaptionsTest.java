package dev.zoop.player;

import android.net.Uri;
import android.widget.TextView;
import java.io.File;
import java.util.List;
import kotlin.Pair;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;
import static dev.zoop.player.MusicTest.advance;
import static dev.zoop.player.MusicTest.choose;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class EmbeddedCaptionsTest {
    // Simulate the native track list and clock. The dialog, player callbacks,
    // MKV reader and subtitle view all run through the app.
    @Implements(value=CompatibilityPlayback.class,isInAndroidSdk=false)
    public static class CompatibilityTracks {
        private int caption=-1;
        @Implementation protected void open(Uri subtitle,Uri audio){}
        @Implementation protected long getTime(){return 1000;}
        @Implementation protected List<Pair<Integer,String>> tracks(boolean text){
            return text?List.of(new Pair<>(2,"English")):List.of(new Pair<>(1,"EAC3"));
        }
        @Implementation protected Integer selected(boolean text){return text?caption:1;}
        @Implementation protected boolean select(boolean text,int id){
            if(text)caption=id;
            return true;
        }
    }
    @Test @Config(shadows=CompatibilityTracks.class)
    public void toggleCompatibilitySubtitlesAfterMenuDismissal()throws Exception{
        File file=new File(System.getProperty("fixtures"),"Text-EAC3.mkv");
        assertTrue(file.isFile());
        var movie=new Entry(Uri.fromFile(file).toString(),file.getName(),"demo","demo",false);
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            var a=ctl.get();
            a.set("decoder",3);a.set("autoSubs",false);a.set("showSubs",false);
            a.playQueue(List.of(movie),0,false);
            advance(300);
            var w=a.getSession();
            assertTrue(w.getUsesCompatibility());
            TextView caption=ReflectionHelpers.callInstanceMethod(w,"getCaption");
            for(int i=0;i<2;i++){
                w.command(Key.SUB);
                var menu=a.getDialog();
                choose(menu.getWindow().getDecorView(),"English");
                assertFalse(menu.isShowing());
                assertEquals(2,a.getPrefs().getInt("watch:vlcTrack3:"+movie.getUri(),-1));
                for(int j=0;j<200&&caption.length()==0;j++){advance(20);Thread.sleep(5);}
                assertTrue(caption.getText().toString(),caption.getText().toString().contains("Second line"));
                w.command(Key.SUB);
                choose(a.getDialog().getWindow().getDecorView(),"Off");
                advance(250);
                assertEquals("",caption.getText().toString());
                assertEquals(-2,a.getPrefs().getInt("watch:track3:"+movie.getUri(),0));
            }
        }
    }
    @Test public void mkv(){check("Text.mkv");}
    @Test public void mp4(){check("Text.mp4");}
    private void check(String name){
        File source=new File(System.getProperty("fixtures"),name);
        assertTrue(source.isFile());
        Entry clip=new Entry(Uri.fromFile(source).toString(),name,"demo","demo",false);
        try(EmbeddedCaptions captions=new EmbeddedCaptions(RuntimeEnvironment.getApplication(),clip,0,1)){
            assertTrue(captions.read(1000000).at(1000000).get(0).text.toString().contains("Second line"));
            var gap=captions.read(5000000);
            assertTrue(gap.at(5000000).isEmpty());
            assertEquals("After seek",captions.read(21000000).at(21000000).get(0).text.toString());
            assertTrue(captions.read(1000000).at(1000000).get(0).text.toString().contains("First line"));
        }
    }
}
