package dev.zoop.player;

import android.graphics.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import java.io.File;
import java.nio.file.Files;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;
import static dev.zoop.player.PlayerUiTest.*;
import static dev.zoop.player.MusicTest.advance;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w360dp-h812dp-xhdpi",shadows=PlayerUiTest.Retriever.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LibraryUpdateTest {
    private void prepare(MainActivity a,List<Entry> rows,String parent){
        a.set("reduceMotion",true);
        a.set("autoSubs",false);
        ReflectionHelpers.setField(a,"generation",99);
        ReflectionHelpers.setField(a,"catalog",rows);
        ReflectionHelpers.setField(a,"folder",parent);
        a.showLibrary();advance(240);
    }
    @Test public void backRestoresFolderPositionInBothLayouts() throws Exception {
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            for(boolean audio:new boolean[]{false,true}){
                ReflectionHelpers.setField(a,"role",audio?1:0);
                if(audio)ReflectionHelpers.setField(a,"musicPage",MusicPage.FOLDERS);
                List<Entry> rows=new ArrayList<>();
                for(int i=0;i<126;i++)rows.add(new Entry("content://test/"+i,audio?"Song.wav":"Clip.mp4",
                    "Folder "+i,"source\nfolder-"+i,audio));
                for(boolean tiled:new boolean[]{false,true}){
                    a.set((audio?"1":"0")+"_folderGrid",tiled);
                    prepare(a,rows,null);
                    for(boolean bottom:new boolean[]{false,true}){
                        ListView list=field(a,"grid");
                        list.setSelectionFromTop(bottom?list.getCount()-2:17,bottom?0:-41);
                        advance(320);
                        int pos=list.getFirstVisiblePosition(), top=list.getChildAt(0).getTop();
                        assertTrue(pos>5);
                        assertEquals(bottom,!list.canScrollVertically(1));
                        ViewGroup strip=(ViewGroup)list.getChildAt(2);
                        strip.getChildAt(0).performClick();advance(240);
                        assertNotNull(field(a,"folder"));
                        if(bottom)ReflectionHelpers.callInstanceMethod(a,"goBack");
                        else byDescription(a.getRoot(),"Back").performClick();
                        advance(360);
                        assertNull(field(a,"folder"));
                        ListView restored=field(a,"grid");
                        assertEquals("row",pos,restored.getFirstVisiblePosition());
                        assertEquals("offset",top,restored.getChildAt(0).getTop());
                        assertEquals(bottom,!restored.canScrollVertically(1));
                    }
                }
            }
        }
    }
    @Test public void tracksAndArtistsHaveIndependentScrollPositions(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            ReflectionHelpers.setField(a,"role",1);
            List<Entry> rows=new ArrayList<>();
            for(int i=0;i<110;i++)rows.add(new Entry("content://test/song"+i,"Song "+i+".wav",
                "Music","sample",true,1,200,"test",180000,0,0,"Artist "+i));
            prepare(a,rows,null);
            ListView tracks=field(a,"grid");
            tracks.setSelectionFromTop(11,-18);advance(310);
            int trackRow=tracks.getFirstVisiblePosition(),trackOffset=tracks.getChildAt(0).getTop();
            MusicTest.choose(a.getRoot(),"Artists");advance(310);
            ListView artists=field(a,"grid");
            artists.setSelectionFromTop(18,-33);advance(310);
            int artistRow=artists.getFirstVisiblePosition(),artistOffset=artists.getChildAt(0).getTop();
            ((ViewGroup)artists.getChildAt(2)).getChildAt(0).performClick();advance(240);
            assertNotNull(field(a,"artist"));
            ReflectionHelpers.callInstanceMethod(a,"goBack");advance(320);
            artists=field(a,"grid");
            assertEquals(artistRow,artists.getFirstVisiblePosition());
            assertEquals(artistOffset,artists.getChildAt(0).getTop());
            MusicTest.choose(a.getRoot(),"Tracks");advance(320);
            tracks=field(a,"grid");
            assertEquals(trackRow,tracks.getFirstVisiblePosition());
            assertEquals(trackOffset,tracks.getChildAt(0).getTop());
        }
    }
    @Test public void selectionAndLastPlayedKeepAnInsetAroundArtAndText() throws Exception {
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            for(boolean audio:new boolean[]{false,true}){
                ReflectionHelpers.setField(a,"role",audio?1:0);
                List<Entry> rows=new ArrayList<>();
                for(int i=0;i<8;i++)rows.add(new Entry("content://test/"+i,"0"+i+" - Track "+i+(audio?".wav":".mp4"),
                    "Samples","test",audio,0,0,"",249000,0,0,"Artist"));
                a.getPrefs().edit().putLong("seen:"+rows.get(1).getUri(),100L).apply();
                for(boolean tiled:new boolean[]{false,true}){
                    a.set((audio?"1":"0")+"_grid",tiled);
                    prepare(a,rows,"test");
                    ListView list=field(a,"grid");
                    ViewGroup row=(ViewGroup)list.getChildAt(list.getHeaderViewsCount()-list.getFirstVisiblePosition());
                    ViewGroup tile=(ViewGroup)row.getChildAt(0);
                    ViewGroup preview=field(tile,"preview");
                    int w=tile.getWidth(),h=tile.getHeight();
                    tile.performLongClick();advance(250);
                    assertTrue(tile.isSelected());
                    assertTrue(preview.getLeft()>=a.getResources().getDisplayMetrics().density*5);
                    assertTrue(w-preview.getRight()>=a.getResources().getDisplayMetrics().density*5);
                    assertTrue(preview.getTop()>0 && preview.getBottom()<h);
                    assertTrue(tile.getPaddingBottom()>0);
                    assertEquals(w,tile.getWidth());assertEquals(h,tile.getHeight());
                    shot(a.getRoot(),"017-selection-"+(audio?"audio":"video")+(tiled?"-grid":"-list"));
                    tile.performClick();advance(240);
                    assertFalse(tile.isSelected());assertEquals(h,tile.getHeight());
                }
            }
        }
    }
    @Test public void noScrollJumpDuringSelection()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            List<Entry> rows=new ArrayList<>();
            for(int i=0;i<120;i++)rows.add(new Entry("content://test/"+i,"Clip "+i+".mp4","Clips","test",false));
            prepare(a,rows,"test");
            ListView list=field(a,"grid");
            list.setSelectionFromTop(43,-52);advance(200);
            int pos=list.getFirstVisiblePosition(), top=list.getChildAt(0).getTop();
            assertTrue(pos>20);
            ViewGroup strip=(ViewGroup)list.getChildAt(2);
            View first=strip.getChildAt(0),second=strip.getChildAt(1);
            first.performLongClick();advance(200);second.performClick();advance(200);
            assertTrue(first.isSelected());assertTrue(second.isSelected());
            assertNotNull(find(a.getRoot(),"2 / 120 selected"));
            for(String name:List.of("Select all","Move to folder","Copy to folder","Share","Rename","Add to playlist","Delete"))
                assertTrue(name,byDescription(a.getRoot(),name).isShown());
            assertFalse(byDescription(a.getRoot(),"Rename").isEnabled());
            byDescription(a.getRoot(),"Select all").performClick();advance(200);
            assertNotNull(find(a.getRoot(),"120 / 120 selected"));
            assertEquals(pos,list.getFirstVisiblePosition());assertEquals(top,list.getChildAt(0).getTop());
            assertSame(list,field(a,"grid"));
            byDescription(a.getRoot(),"Deselect all").performClick();advance(200);
            assertSame(list,field(a,"grid"));assertEquals(pos,list.getFirstVisiblePosition());
            assertEquals(top,list.getChildAt(0).getTop());
        }
    }
    @Test public void folderResumeIgnoresOtherFolderWithSameName() throws Exception {
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            Entry first=tone(false,"One.mp4"),next=tone(false,"Two.mp4");
            Entry other=new Entry(tone(false,"Three.mp4").getUri(),"Three.mp4","Samples","other",false);
            prepare(a,List.of(first,next,other),"test");
            a.saveTime(first,11000,300000);advance(200);
            a.saveTime(next,37000,300000);advance(200);
            a.saveTime(other,51000,300000);
            a.showLibrary();advance(200);
            TextView marked=(TextView)find(a.getRoot(),"Two");
            assertEquals(a.getAccent(),marked.getCurrentTextColor());
            shot(a.getRoot(),"012-folder");
            byDescription(a.getRoot(),"Resume in this folder").performClick();
            assertEquals(next,a.getSession().getNow());
            assertEquals(37000,a.getSession().getPosition());
        }
    }
    @Test public void newBadgeRespectsAgeAndFirstPlay()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            long now=System.currentTimeMillis();
            Entry recent=new Entry("content://test/fresh","Fresh.mp4","Test","test",false,0,0,"",92000,1080,now-47*3600000L);
            Entry old=new Entry("content://test/old","Old.mp4","Test","test",false,0,0,"",93000,1080,now-49*3600000L);
            prepare(a,List.of(recent,old),"test");
            assertTrue(find(a.getRoot(),"NEW").isShown());
            shot(a.getRoot(),"012-new");
            a.startedPlaying(recent);a.showLibrary();advance(150);
            assertNull(find(a.getRoot(),"NEW"));
        }
    }
    @Test public void cropMovesAndRestores(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            Bitmap bitmap=Bitmap.createBitmap(320,160,Bitmap.Config.ARGB_8888);
            Wallpaper w=new Wallpaper(a,bitmap,true);w.enableGestures();
            a.getRoot().addView(w,-1,-1);advance(150);
            Matrix before=new Matrix(w.getImageMatrix());
            swipe(w,400,800,190,800);
            assertNotEquals(before,w.getImageMatrix());w.save();
            Wallpaper copy=new Wallpaper(a,bitmap,false);a.getRoot().addView(copy,-1,-1);advance(150);
            float[] values=new float[9],restored=new float[9];
            w.getImageMatrix().getValues(values);copy.getImageMatrix().getValues(restored);
            assertArrayEquals(values,restored,.5f);copy.reset();assertEquals(before,copy.getImageMatrix());
        }
    }
    @Test public void nativeTextureWithoutReadablePixelsStillMoves(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            CaptionOverlay cc=new CaptionOverlay(a,()->true,()->true,
                ()->kotlin.Unit.INSTANCE,()->kotlin.Unit.INSTANCE,()->kotlin.Unit.INSTANCE);
            a.getRoot().addView(cc,-1,-1);
            cc.getText().setTextSize(18);
            TextureView layer=cc.attachNative();advance(250);
            float h=cc.getHeight(),x=cc.getWidth()*.5f,y=h*.79f;
            float top=layer.getTranslationY();
            assertTrue("No safe bottom inset",top<=-h*.11f);
            swipe(cc,x,y,x,y-220);advance(100);
            assertEquals(top-220,layer.getTranslationY(),3);
            assertTrue(a.getPrefs().contains("subtitleCenterY"));
        }
    }
    @Test public void largeCaptionsFitLandscape(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            CaptionOverlay cc=new CaptionOverlay(a,()->true,()->false,
                ()->kotlin.Unit.INSTANCE,()->kotlin.Unit.INSTANCE,()->kotlin.Unit.INSTANCE);
            a.getRoot().addView(cc,700,310);
            cc.getText().setTextSize(36);
            cc.show("First line\nSecond line\nThird line\nFinal line",List.of());advance(120);
            View block=field(cc,"cue");
            assertTrue(cc.getText().getLineCount()>=4);
            assertTrue(block.getY()+block.getHeight()*block.getScaleY()<=cc.getHeight()-20);
            assertTrue(block.getY()>=0);
        }
    }
    @Test public void rootDockFromAudioPlaysLastVideo(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            Entry movie=tone(false,"Video.mp4"),song=tone(true,"Song.mp3");
            prepare(a,List.of(movie,song),null);
            a.saveTime(movie,25000,300000);a.saveTime(song,40000,300000);
            byDescription(a.getRoot(),"Audio").performClick();advance(160);
            byDescription(a.getRoot(),"Resume last video").performClick();
            assertEquals(movie,a.getSession().getNow());
            assertEquals(25000,a.getSession().getPosition());
        }
    }
    @Test public void dockPausesAndResumesActiveSongInPlace()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            Entry song=tone(true,"Mix.wav");
            prepare(a,List.of(song),null);
            byDescription(a.getRoot(),"Audio").performClick();advance(240);
            a.playQueue(List.of(song),0,true);
            Watch w=a.getSession();
            for(int i=0;i<200&&!w.isPlaying();i++){advance(20);Thread.sleep(8);}
            assertTrue(w.isPlaying());
            w.back();advance(250);
            View dock=field(a,"navigation");
            shot(dock,"013-playing");
            assertNotNull(byDescription(dock,"Pause"));
            byDescription(dock,"Pause").performClick();advance(160);
            assertFalse(w.getWantsPlay());
            byDescription(dock,"Play").performClick();advance(160);
            assertTrue(w.getWantsPlay());
            assertFalse(w.getFull());assertSame(w,a.getSession());
        }
    }
    @Test public void folderTriangleAndCardHaveSeparateActions(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            var a=ctl.get();
            Entry first=tone(false,"One.mp4"),second=tone(false,"Two.mp4");
            prepare(a,List.of(first,second),null);
            a.saveTime(second,24000,300000);
            a.showLibrary();advance(200);
            byDescription(a.getRoot(),"Play "+first.getFolder()).performClick();advance(100);
            assertEquals(second,a.getSession().getNow());
            a.exitPlayer();advance(150);
            MusicTest.choose(a.getRoot(),first.getFolder());advance(100);
            assertEquals(first.getParent(),field(a,"folder"));
            assertNotNull(byDescription(a.getRoot(),"Resume in this folder"));
        }
    }
    private TextView lyrics(View v){
        if(v instanceof TextView t&&t.getText().toString().contains("Verse 1"))return t;
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++){
            TextView result=lyrics(g.getChildAt(i));if(result!=null)return result;
        }
        return null;
    }
    private void active(TextView label,String value){
        Spanned text=(Spanned)label.getText();
        ForegroundColorSpan[] spans=text.getSpans(0,text.length(),ForegroundColorSpan.class);
        assertEquals(1,spans.length);
        assertEquals(value,text.subSequence(text.getSpanStart(spans[0]),text.getSpanEnd(spans[0])).toString());
    }
    @Test public void lyricsFollowSeekAndDisappearOnNextSong()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            Entry song=tone(true,"LyricTest.wav"),plain=tone(true,"Instrumental.wav");
            File lrc=new File(a.getCacheDir(),"LyricTest.lrc");
            StringBuilder data=new StringBuilder();
            for(int i=0;i<40;i++)data.append(String.format(Locale.US,"[00:%02d.00]Verse %d\n",i,i));
            Files.write(lrc.toPath(), data.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            a.playQueue(List.of(song,plain),0,false);
            Watch w=a.getSession();
            for(int i=0;i<150&&(!w.getHasLyrics()||w.getDuration()<=0);i++){advance(25);Thread.sleep(10);}
            advance(200);
            View button=byDescription(a.getRoot(),"Lyrics");
            assertTrue(w.getHasLyrics());assertTrue(button.isShown());
            button.performClick();advance(350);
            TextView text=lyrics(a.getDialog().getWindow().getDecorView());
            assertNotNull(text);active(text,"Verse 0");
            w.seek(22000);advance(800);active(text,"Verse 22");
            shot(a.getDialog().getWindow().getDecorView(),"012-lyrics");
            ScrollView scroll=(ScrollView)text.getParent().getParent();
            assertTrue("Text "+text.getHeight()+" in viewport "+scroll.getHeight()+" at "+scroll.getScrollY(),scroll.getScrollY()>0);
            w.seek(2000);advance(450);active(text,"Verse 2");
            w.start(1,false);advance(500);
            assertFalse(w.getHasLyrics());assertFalse(byDescription(a.getRoot(),"Lyrics").isShown());
            assertNull(a.getDialog());
        }
    }
}
