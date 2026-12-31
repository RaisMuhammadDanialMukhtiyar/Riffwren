package dev.zoop.player;

import static dev.zoop.player.PlayerUiTest.*;
import static org.junit.Assert.*;
import android.os.Looper;
import android.media.AudioManager;
import android.view.*;
import android.widget.*;
import java.time.Duration;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w390dp-h840dp-xhdpi",shadows=PlayerUiTest.Retriever.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MusicTest {
    static void advance(long ms){Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));}
    static Entry song(String title,String folder,String artist) {
        return new Entry(tone(true,title).getUri(),title+".wav",folder,folder,true,1,200,"test",300000,0,0,artist);
    }
    static List<Entry> tracks(){
        return Arrays.asList(song("High Tide","Coast","Night Drive"),song("Stargazer","Home","Orion"),
            song("The long way home","Dusk","night drive"),song("Uncredited","Coast",""));
    }
    static void choose(View root,String name){
        View v=find(root,name);
        assertNotNull(name,v);
        while(!v.isClickable())v=(View)v.getParent();
        assertTrue(v.performClick());
    }
    @Test public void artistLibraryAndQueue()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            ReflectionHelpers.setField(a,"generation",99);
            List<Entry> entries=tracks();
            ReflectionHelpers.setField(a,"catalog",entries);
            a.showLibrary();advance(200);
            byDescription(a.getRoot(),"Audio").performClick();advance(400);
            choose(a.getRoot(),"Folders");advance(300);
            choose(a.getRoot(),"Artists");advance(300);
            shot(a.getRoot(),"019-artists");
            assertNotNull(find(a.getRoot(),"2 tracks"));
            assertNotNull(find(a.getRoot(),"Unknown artist"));
            choose(a.getRoot(),"Night Drive");advance(300);
            assertNotNull(find(a.getRoot(),"The long way home"));
            assertNull(find(a.getRoot(),"Stargazer"));
            choose(a.getRoot(),"High Tide");advance(400);
            assertEquals(Arrays.asList(entries.get(0),entries.get(2)),a.getSession().getQueue());
        }
    }
    @Test public void queueSettingsAndVideoIsolation()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            List<Entry> entries=tracks();
            a.getPrefs().edit().putLong("resume:"+entries.get(2).getUri(),46000L).apply();
            a.playQueue(entries,2,false);advance(400);
            Watch w=a.getSession();
            assertEquals(0,w.getPosition());
            w.shuffleQueue();assertSame(entries.get(2),w.getNow());
            assertTrue(w.isShuffled());
            w.command(Key.REPEAT);advance(300);
            View sheet=a.getDialog().getWindow().getDecorView();
            shot(sheet,"019-loop");
            choose(sheet,"Loop queue");advance(150);
            assertEquals("All",w.getMusicRepeat());
            assertFalse(a.getPrefs().contains("endMode"));
            a.playQueue(entries,1,false);advance(300);
            w=a.getSession();assertTrue(w.isShuffled());
            assertSame(entries.get(1),w.getQueue().get(0));
            assertEquals("All",w.getMusicRepeat());
            w.shuffleQueue();assertEquals(entries,w.getQueue());assertSame(entries.get(1),w.getNow());
            w.start(2,false);advance(200);assertEquals(0,w.getPosition());
            a.playQueue(entries,0,false);advance(250);
            w=a.getSession();assertFalse(w.isShuffled());
            w.command(Key.PREV);assertEquals(entries.get(3),w.getNow());
            w.command(Key.NEXT);assertEquals(entries.get(0),w.getNow());
            w.shuffleQueue();
            Entry movie=tone(false,"Mountain.mp4");a.saveTime(movie,31000L,300000L);
            a.playQueue(Collections.singletonList(movie),0,false);advance(400);
            w=a.getSession();assertFalse(w.isShuffled());assertEquals(31000,w.getPosition());
            assertFalse(w.musicVolumeKey(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_VOLUME_UP)));
            assertTrue(a.getPrefs().getBoolean("music.shuffle",false));
        }
    }
    static void checkTransport(Watch w){
        FrameLayout deck=field(w,"deck");
        SeekBar rail=field(deck,"seek");
        for(String name:List.of("Back 10 seconds","Previous","Play","Next","Forward 10 seconds")){
            View button=byDescription(deck,name);
            assertNotNull(name,button);
            assertTrue("Seek bar overlaps "+name,rail.getTop()>=button.getBottom());
        }
        View time=field(deck,"elapsedText");
        assertTrue("Seek bar overlaps time",time.getTop()>=rail.getBottom());
    }
    private static android.graphics.Bitmap drawRail(SeekBar rail){
        var frame=android.graphics.Bitmap.createBitmap(rail.getWidth(),rail.getHeight(),android.graphics.Bitmap.Config.ARGB_8888);
        rail.draw(new android.graphics.Canvas(frame));
        return frame;
    }
    @Test public void reducedMotionShowsProgressAndStaysClearOfButtons()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            a.playQueue(tracks(),0,false);
            Watch w=a.getSession();
            advance(450);
            checkTransport(w);
            SeekBar rail=field(field(w,"deck"),"seek");
            rail.setProgress(2500);
            var first=drawRail(rail);
            int y=rail.getHeight()/2,x=rail.getWidth()/2;
            int rest=first.getPixel(x,y);
            assertTrue(android.graphics.Color.alpha(rest)>0);
            assertNotEquals(rest,first.getPixel(x/3,y));
            assertTrue("Continuous track",java.util.stream.IntStream.range(x/3,x).allMatch(i->
                android.graphics.Color.alpha(first.getPixel(i,y))>0));
            rail.setProgress(7500);
            var second=drawRail(rail);
            assertNotEquals(rest,second.getPixel(x,y));
            assertEquals(0,second.getPixel(x,y/3));
            assertTrue(second.sameAs(drawRail(rail)));
            w.seek(105000);advance(500);
            shot(a.getRoot(),"010-music");
        }
    }
    @Test public void waveMovesOnlyOnPlayedSideAndFlattensForTouchAndPause()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",false);
            a.playQueue(tracks(),0,true);
            Watch w=a.getSession();
            for(int i=0;i<200&&!w.isPlaying();i++){advance(20);Thread.sleep(8);}
            assertTrue(w.isPlaying());
            w.seek(80000);advance(340);
            SeekBar rail=field(field(w,"deck"),"seek");
            rail.clearFocus();
            // Robolectric drains the synthetic PCM much faster than real time.
            // Hold the thumb fixed across frames to isolate the waveform animation.
            rail.setProgress(5200);drawRail(rail);advance(250);
            rail.setProgress(5200);var first=drawRail(rail);advance(310);
            rail.setProgress(5200);
            var second=drawRail(rail);
            int h=rail.getHeight(),width=rail.getWidth(),quarter=width/4;
            assertTrue("Played range should ripple",java.util.stream.IntStream.range(quarter/2,quarter)
                .anyMatch(x->first.getPixel(x,h/2-7)!=second.getPixel(x,h/2-7)));
            assertEquals(first.getPixel(3*quarter,h/2),second.getPixel(3*quarter,h/2));
            assertTrue(android.graphics.Color.alpha(first.getPixel(3*quarter,h/2+5))>0);
            shot(a.getRoot(),"017-wave");
            touch(rail,MotionEvent.ACTION_DOWN,quarter,h/2);
            touch(rail,MotionEvent.ACTION_MOVE,quarter+40,h/2);
            var scrub=drawRail(rail);advance(220);
            assertTrue(scrub.sameAs(drawRail(rail)));
            touch(rail,MotionEvent.ACTION_UP,quarter+40,h/2);
            w.remote("pause");advance(500);
            var paused=drawRail(rail);advance(310);
            assertTrue(paused.sameAs(drawRail(rail)));
        }
    }
    @Test public void miniPlayerKeepsControlsAndDragCanBeCancelled()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.playQueue(tracks(),0,false);advance(650);
            Watch w=a.getSession();
            View host=field(w,"host"),body=field(a,"body");
            touch(host,MotionEvent.ACTION_DOWN,330,340);
            touch(host,MotionEvent.ACTION_MOVE,330,454);
            assertTrue(host.getTranslationY()>0);assertTrue(body.isShown());
            touch(host,MotionEvent.ACTION_CANCEL,330,454);advance(360);
            assertEquals(0f,host.getTranslationY(),0f);
            assertTrue(w.getFull());assertFalse(body.isShown());
            w.back();advance(360);
            View mini=field(a,"mini");
            View play=byDescription(mini,"Play");
            assertNotNull(find(mini,"Night Drive"));assertNotNull(play);
            byDescription(mini,"Next").performClick();advance(260);
            assertFalse(w.getWantsPlay());assertSame(play,byDescription(mini,"Play"));
            assertNotNull(find(mini,"Stargazer"));assertNotNull(find(mini,"Orion"));
            play.performClick();advance(360);
            assertTrue(w.getWantsPlay());assertSame(play,byDescription(mini,"Pause"));
            shot(mini,"017-mini");
            byDescription(mini,"Expand").performClick();advance(360);
            assertTrue(w.getFull());assertFalse(body.isShown());
            assertEquals(0f,host.getTranslationY(),0f);
        }
    }
    @Test public void seekingAndTransportAreIndependent()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            a.playQueue(tracks(),0,false);
            Watch w=a.getSession();
            for(int i=0;i<150&&w.getDuration()<1000;i++){advance(20);Thread.sleep(5);}
            advance(450);
            checkTransport(w);
            View deck=field(w,"deck");
            SeekBar rail=field(deck,"seek");
            float x=rail.getLeft()+rail.getWidth()/2f;
            float y=rail.getTop()+rail.getHeight()/2f;
            touch(deck,MotionEvent.ACTION_DOWN,x,y);touch(deck,MotionEvent.ACTION_UP,x,y);advance(100);
            assertEquals(w.getDuration()/2,w.getPosition(),1000);
            View next=byDescription(deck,"Next");
            x=next.getLeft()+next.getWidth()/2f;
            y=next.getTop()+next.getHeight()/2f;
            touch(deck,MotionEvent.ACTION_DOWN,x,y);touch(deck,MotionEvent.ACTION_UP,x,y);advance(100);
            assertEquals("Stargazer",w.getNow().getTitle());
        }
    }
    @Test public void fixedDeckAndVolumeKeys()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            a.playQueue(tracks(),0,false);advance(700);
            Watch w=a.getSession();
            View host=field(w,"host"),audio=field(w,"audio"),deck=field(w,"deck");
            View play=byDescription(host,"Play");
            assertNotNull(play);
            touch(host,MotionEvent.ACTION_DOWN,575,410);
            touch(host,MotionEvent.ACTION_MOVE,205,445);
            assertEquals(0f,audio.getTranslationX(),0f);
            assertEquals(0f,host.getTranslationY(),0f);
            touch(host,MotionEvent.ACTION_UP,140,463);
            assertEquals("Stargazer",w.getNow().getTitle());
            assertEquals(0f,audio.getTranslationX(),0f);
            advance(600);
            assertSame(play,byDescription(deck,"Play"));
            assertFalse(w.getWantsPlay());
            assertEquals(0,w.getPosition());
            byDescription(deck,"Shuffle").performClick();
            shot(a.getRoot(),"019-player");
            AudioManager am=a.getSystemService(AudioManager.class);
            int stream=AudioManager.STREAM_MUSIC;
            int before=am.getStreamMaxVolume(stream)/2;
            am.setStreamVolume(stream,before,0);
            assertTrue(a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_VOLUME_UP)));
            assertTrue(a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_VOLUME_UP)));
            advance(250);
            assertEquals(before+1,am.getStreamVolume(stream));
            PopupWindow panel=field(field(w,"musicPanel"),"popup");
            assertTrue(panel.isShowing());
            assertNotNull(byDescription(panel.getContentView(),"Music volume"));
            shot(panel.getContentView(),"019-volume");
            advance(3100);assertFalse(panel.isShowing());
            byDescription(deck,"Equalizer").performClick();advance(300);
            View eq=a.getDialog().getWindow().getDecorView();
            choose(eq,"Bass");advance(100);
            shot(eq,"019-eq");
            assertTrue(a.getPrefs().getBoolean("music.eq",false));
            assertEquals(10,a.getPrefs().getInt("music.band0",0));
            assertNotNull(byDescription(eq,"16000 Hz"));
            assertTrue(a.getDialog().dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_VOLUME_DOWN)));
            advance(250);assertEquals(before,am.getStreamVolume(stream));
            assertTrue(panel.isShowing());
            a.getDialog().dismiss();advance(150);
            assertFalse(panel.isShowing());
            a.playQueue(tracks(),3,false);advance(200);
            PlaybackEngine engine=field(a.getSession(),"engine");
            MusicFilter filter=field(engine.getGain(),"music");
            assertTrue(filter.getTarget().getEnabled());
            a.playQueue(Collections.singletonList(tone(false,"Movie")),0,false);
            engine=field(a.getSession(),"engine");
            filter=field(engine.getGain(),"music");
            assertNull(filter.getTarget());
        }
    }
    @Test public void albumPaletteAndNonSquareArt(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            var red=android.graphics.Bitmap.createBitmap(500,250,android.graphics.Bitmap.Config.ARGB_8888);
            var blue=android.graphics.Bitmap.createBitmap(250,500,android.graphics.Bitmap.Config.ARGB_8888);
            red.eraseColor(android.graphics.Color.RED);
            blue.eraseColor(android.graphics.Color.BLUE);
            assertNotEquals(AlbumColors.Companion.from(red).getMiddle(),AlbumColors.Companion.from(blue).getMiddle());
            for(var input:List.of(red,blue)){
                MusicCover cover=new MusicCover(a);
                cover.setImageBitmap(input);
                int spec=View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY);
                cover.measure(spec,spec);cover.layout(0,0,400,400);
                var frame=android.graphics.Bitmap.createBitmap(400,400,android.graphics.Bitmap.Config.ARGB_8888);
                cover.draw(new android.graphics.Canvas(frame));
                assertEquals(input.getPixel(0,0),frame.getPixel(200,200));
                boolean horizontal=input==red;
                assertEquals(0,frame.getPixel(horizontal?1:101,horizontal?101:1));
                assertEquals(0,frame.getPixel(horizontal?200:50,horizontal?50:200));
                assertEquals(input.getPixel(0,0),frame.getPixel(horizontal?2:200,horizontal?200:2));
            }
        }
    }
    @Test public void repeatOneAndPartialLoop() throws InterruptedException {
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            a.playQueue(tracks(),0,false);advance(500);
            Watch w=a.getSession();
            w.command(Key.REPEAT);
            choose(a.getDialog().getWindow().getDecorView(),"Repeat one");
            assertEquals("1",w.getMusicRepeat());
            w.onPlaybackStateChanged(androidx.media3.common.Player.STATE_ENDED);
            assertEquals("High Tide",w.getNow().getTitle());
            // A simulated playback end can arrive before ExoPlayer has loaded the WAV timeline.
            PlaybackEngine engine=field(w,"engine");
            for(int i=0;i<300 && !engine.getPlayer().isCurrentMediaItemSeekable();i++){
                advance(20);
                Thread.sleep(5);
            }
            assertTrue("WAV timeline is not seekable",engine.getPlayer().isCurrentMediaItemSeekable());
            engine.getPlayer().pause();
            w.seek(1500);
            w.command(Key.REPEAT);
            choose(a.getDialog().getWindow().getDecorView(),"Set loop start A");
            w.seek(4600);
            w.command(Key.REPEAT);
            choose(a.getDialog().getWindow().getDecorView(),"Set loop end B");
            assertEquals("A–B",w.getMusicRepeat());
            assertEquals(1500,w.getPosition(),20);
            w.start(1,false);
            assertEquals("1",w.getMusicRepeat());
            assertEquals(0,w.getPosition());
        }
    }
    @Test public void oldLibraryRetainsRowsAndAcceptsArtists(){
        try(var db=android.database.sqlite.SQLiteDatabase.create(null);
            var index=new LibraryIndex(RuntimeEnvironment.getApplication())){
            db.execSQL("CREATE TABLE details(uri TEXT PRIMARY KEY,modified INTEGER,size INTEGER,duration INTEGER,pixels INTEGER)");
            db.execSQL("CREATE TABLE library(uri TEXT PRIMARY KEY, name TEXT, folder TEXT, parent TEXT, audio INTEGER, modified INTEGER, bytes INTEGER, source TEXT, duration INTEGER, pixels INTEGER, discovered INTEGER)");
            db.execSQL("INSERT INTO library VALUES('u','a.mp3','Music','p',1,1,12,'s',10000,0,1)");
            index.onUpgrade(db,2,3);
            try(var cursor=db.rawQuery("SELECT artist,duration FROM library",null)){
                assertTrue(cursor.moveToFirst());assertTrue(cursor.isNull(0));assertEquals(10000,cursor.getInt(1));
            }
            db.execSQL("INSERT INTO details VALUES('u',1,12,10000,0,'Orion')");
            var items=tracks();
            index.saveListing(73,Collections.emptyMap(),items,new android.os.CancellationSignal());
            var restored=index.listing(73);
            for(Entry e:items)assertEquals(e,restored.get(e.getUri()));
        }
    }
    @Test @Config(qualifiers="w840dp-h390dp-land-xhdpi") public void landscape()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            a.playQueue(tracks(),0,false);advance(500);
            Watch w=a.getSession();
            View art=field(w,"artPanel"),deck=field(w,"deck");
            assertTrue(art.getRight()<byDescription(deck,"Equalizer").getLeft());
            checkTransport(w);
            shot(a.getRoot(),"010-wide");
        }
    }
}
