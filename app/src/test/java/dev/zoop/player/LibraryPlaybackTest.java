package dev.zoop.player;

import static dev.zoop.player.PlayerUiTest.*;
import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Looper;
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
@Config(sdk=34,qualifiers="w360dp-h812dp-xhdpi",shadows=PlayerUiTest.Retriever.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LibraryPlaybackTest {
    private void advance(long ms){Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));}
    private void collect(View v,List<FolderArtwork> covers){
        if(v instanceof FolderArtwork cover)covers.add(cover);
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)collect(g.getChildAt(i),covers);
    }
    private Bitmap render(View view){
        Bitmap bitmap=Bitmap.createBitmap(view.getWidth(),view.getHeight(),Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        return bitmap;
    }
    private void assertTintChanged(String part,int reference,int actual){
        assertTrue(part+" must be visible",Color.alpha(actual)>0);
        assertTrue(part+" should visibly change with the theme",
            Math.abs(Color.red(reference)-Color.red(actual))>=16||
            Math.abs(Color.green(reference)-Color.green(actual))>=16||
            Math.abs(Color.blue(reference)-Color.blue(actual))>=16);
    }
    @Test public void stackedFoldersAndVideoPreviews()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            a.set("reduceMotion",true);a.set("theme",19);
            ReflectionHelpers.setField(a,"generation",99);
            List<Entry> rows=new ArrayList<>();
            for(String dir:new String[]{"Series 01","Camera","Movies","Travel","Nature","Diving","Downloads","Clips","City","Shows","Studio","Classics","Favorites","New","Holidays"}){
                for(int i=1;i<4;i++){
                    String name="The_Expedition_S02E0"+i+"_Mountain_Pass.mkv";
                    rows.add(new Entry("content://unavailable.provider/"+rows.size(),name,dir,"device:primary\nMovies/"+dir,false,0,4000000L,"MediaStore",3600000L,2160,System.currentTimeMillis()));
                }
            }
            ReflectionHelpers.setField(a,"catalog",rows);
            a.saveTime(rows.get(0),1650000,3600000);
            a.showLibrary();
            List<FolderArtwork> covers=new ArrayList<>();
            for(int i=0;i<100;i++){
                advance(70);Thread.sleep(15);
                covers.clear();collect(a.getRoot(),covers);
                if(covers.size()>=3)break;
            }
            shot(a.getRoot(),"018-library");
            assertTrue(byDescription(a.getRoot(),"3 videos").isShown());
            assertEquals("3 new videos",covers.get(0).getStateDescription());
            assertNotNull(find(a.getRoot(),"Continue watching"));
            assertTrue(hasLabel(a.getRoot(),"Search"));
            assertTrue(covers.size()>=3);
            int[] tints={0xff2c5547,0xff2e4a5f,0xff4b435b,0xff514a37};
            for(int i=0;i<covers.size();i++){
                var art=covers.get(i);
                var picture=render(art);
                int w=art.getWidth();
                int face=picture.getPixel(w/2,w/2);
                assertEquals(tints[i%4],face);
                assertNotEquals(face,picture.getPixel(w/2,w/10));
                assertNotEquals(picture.getPixel(w/2,w/10),picture.getPixel(w/2,w/30));
                assertEquals(Color.WHITE,picture.getPixel(w*15/100,w*28/100));
                assertEquals(0xff8fe3bf,picture.getPixel(w*90/100,w*31/100));
                assertNull(art.getTag(R.id.mediaKey));
                assertEquals(.858f*w,art.getHeight(),1);
            }
            assertNull(find(a.getRoot(),"03:00:00"));
            assertNull(find(a.getRoot(),"3 Videos"));
            int[] p=new int[2];covers.get(0).getLocationOnScreen(p);
            for(int i=1;i<3;i++){
                int[] q=new int[2];covers.get(i).getLocationOnScreen(q);
                assertEquals(p[1],q[1]);assertTrue(q[0]>p[0]);
            }
            View header=field(a,"header");
            assertEquals(header.getHeight()+Math.round(24*a.getResources().getDisplayMetrics().density),((View)header.getParent()).getHeight());
            assertTrue(header.getHeight()<a.getRoot().getHeight()/4);
            assertTrue(p[1]>header.getHeight());
            System.out.println("Stacked folders "+covers.size()+" size "+covers.get(0).getWidth()+"x"+covers.get(0).getHeight());
            a.set("theme",10);a.showLibrary();advance(200);covers.clear();collect(a.getRoot(),covers);
            var dark=render(covers.get(0));
            int w=dark.getWidth();
            assertTintChanged("Folder face",tints[0],dark.getPixel(w/2,w/2));
            assertTintChanged("Folder count",0xff8fe3bf,dark.getPixel(w*90/100,w*31/100));
            var dock=render(field(a,"navigation"));
            assertEquals("Glass must stay inside the pill",0,Color.alpha(dock.getPixel(2,2)));
            shot(a.getRoot(),"018-dark");
            ((View)covers.get(0).getParent().getParent()).performClick();
            for(int i=0;i<80&&loadedImages(a.getRoot())<3;i++){advance(45);Thread.sleep(15);}
            assertEquals(3,loadedImages(a.getRoot()));
        }
    }
    @Test public void folderStylePickerUpdatesLibraryAndSettings()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            ReflectionHelpers.setField(a,"generation",99);
            ReflectionHelpers.setField(a,"catalog",Collections.singletonList(
                new Entry("content://local/1","Clip.mp4","Movies","movies",false)));
            a.showLibrary();advance(200);
            var covers=new ArrayList<FolderArtwork>();
            collect(a.getRoot(),covers);
            var stacked=render(covers.get(0));
            a.themes();advance(100);
            MusicTest.choose(a.getDialog().getWindow().getDecorView(),"Folder style");
            shot(a.getDialog().getWindow().getDecorView(),"015-style");
            MusicTest.choose(a.getDialog().getWindow().getDecorView(),"Classic");advance(200);
            assertEquals(1,a.getPrefs().getInt("folderStyle",-1));
            covers.clear();collect(a.getRoot(),covers);
            assertFalse(stacked.sameAs(render(covers.get(0))));
            a.settings();
            MusicTest.choose(a.getRoot(),"Appearance and themes");
            assertNotNull(find(a.getRoot(),"Classic"));
            MusicTest.choose(a.getRoot(),"Folder style");
            MusicTest.choose(a.getDialog().getWindow().getDecorView(),"Stacked");advance(200);
            assertEquals(0,a.getPrefs().getInt("folderStyle",-1));
        }
    }
    private int loadedImages(View view){
        if(view instanceof ImageView image&&image.getTag(R.id.mediaKey)!=null&&image.getDrawable()!=null)return 1;
        int n=0;
        if(view instanceof ViewGroup g){
            for(int i=0;i<g.getChildCount();i++)n+=loadedImages(g.getChildAt(i));
        }
        return n;
    }
    @Test public void compactRecentItemUsesPreview()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            ReflectionHelpers.setField(a,"generation",99);
            Entry entry=new Entry("content://unavailable.provider/1","Clip.mp4","Series","device:primary/series",false,0,2000000,"MediaStore",60000,1080);
            ReflectionHelpers.setField(a,"catalog",Collections.singletonList(entry));
            a.saveTime(entry,20000,60000);a.showLibrary();
            for(int i=0;i<80&&loadedImages(a.getRoot())<1;i++){advance(45);Thread.sleep(15);}
            assertEquals(1,loadedImages(a.getRoot()));
            assertNotNull(find(a.getRoot(),"Continue watching"));
            View card=(View)byDescription(a.getRoot(),"Play").getParent();
            assertTrue(card.getWidth()<=a.getRoot().getWidth()*.8f);
            assertTrue(card.getHeight()<=132);
            assertTrue(card.getHeight()>=96);
        }
    }
    @Test @Config(qualifiers="w840dp-h390dp-land-xhdpi") public void barsOnlyOnSwipedSide()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);a.set("autoRotate",false);
            a.playQueue(Collections.singletonList(tone(false,"Winter.mp4")),0,false);
            Watch w=a.getSession();
            advance(230);
            View host=field(w,"host"),left=field(w,"lightBar"),right=field(w,"volumeBar"),digits=field(w,"speedReadout");
            ControlDeck deck=field(w,"deck");deck.reveal();
            assertTrue(left.getLeft()>host.getWidth()*.14f);
            assertTrue(right.getRight()<host.getWidth()*.86f);
            assertTrue(left.getRight()<host.getWidth()/2);
            assertTrue(right.getLeft()>host.getWidth()/2);
            assertNotEquals(View.VISIBLE,left.getVisibility());assertNotEquals(View.VISIBLE,right.getVisibility());
            for(int i=0;i<4;i++){
                boolean volume=i%2==0;
                int x=volume?1290:355;
                swipe(host,x,350,x,520);
                assertEquals(View.VISIBLE,(volume?right:left).getVisibility());
                assertNotEquals(View.VISIBLE,(volume?left:right).getVisibility());
                assertNotEquals(View.VISIBLE,digits.getVisibility());
                if(i>1)advance(1090);else advance(200);
            }
            deck.reveal();
            assertNotEquals(View.VISIBLE,left.getVisibility());assertNotEquals(View.VISIBLE,right.getVisibility());
        }
    }
    @Test public void newSolidThemesAndAspectPresets()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            Set<Integer> colors=new HashSet<>();
            for(int i=13;i<=18;i++){
                a.set("theme",i);a.showLibrary();advance(80);
                assertTrue(a.getSolid());
                assertEquals(i<=15,a.getLight());
                assertFalse(a.getGlass());
                colors.add(a.getPalette().getBg());
            }
            assertEquals(6,colors.size());
            PlaybackRules rules=PlaybackRules.INSTANCE;
            assertEquals(Arrays.asList("Fit","Fill","Original","16:9","4:3","21:9"),new ArrayList<>(rules.getRatios().values()));
            int r=rules.initialRatio(18);
            assertEquals(0,r);
            for(int i=0;i<6;i++)r=rules.nextRatio(r);
            assertEquals(0,r);
        }
    }
    @Test public void diskPreviewSurvivesRepositoryAndIsVersioned()throws Exception{
        var app=RuntimeEnvironment.getApplication();
        var prefs=app.getSharedPreferences("zoop",0);
        Entry clip=new Entry("content://unavailable.provider/cache","sample.mkv","Video","Video",false,42L,100L,"MediaStore",60000L,2160);
        String key="v9:0:0:"+clip.getUri()+"@42:100";
        ThumbnailCache cache=new ThumbnailCache(app);
        FolderRepository repo=new FolderRepository(app,prefs);
        try{
            ImageView image=new ImageView(app);
            repo.image(image,clip,true);
            for(int i=0;i<100&&cache.read(key)==null;i++){advance(25);Thread.sleep(15);}
            assertNotNull(image.getDrawable());
            assertNotNull(new ThumbnailCache(app).read(key));
            assertNull(cache.read("v9:0:0:"+clip.getUri()+"@43:100"));
            assertNull(cache.read("v9:1:0:"+clip.getUri()+"@42:100"));
            assertNull(cache.read(clip.getUri()+"@42:100"));
        }finally{repo.close();}
    }
    @Test public void reopenListing(){
        var app=RuntimeEnvironment.getApplication();
        var signal=new android.os.CancellationSignal();
        Entry clip=new Entry("content://test/one","one.mp4","Test","test",false,4,100,"MediaStore",60000L,1080,1234L);
        try(LibraryIndex index=new LibraryIndex(app)){
            index.saveListing(42,Collections.emptyMap(),Collections.singletonList(clip),signal);
        }
        try(LibraryIndex index=new LibraryIndex(app)){
            assertEquals(clip,index.listing(42).get(clip.getUri()));
            assertTrue(index.listing(43).isEmpty());
            index.saveListing(42,index.listing(42),Collections.emptyList(),signal);
            assertTrue(index.listing(42).isEmpty());
        }
    }
    @Test public void dragTextAndMultipleBitmapCaptionsVertically(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            CaptionOverlay overlay=new CaptionOverlay(a,()->true,()->false,
                ()->kotlin.Unit.INSTANCE,()->kotlin.Unit.INSTANCE,()->kotlin.Unit.INSTANCE);
            a.getRoot().addView(overlay,-1,-1);
            overlay.getText().setTextSize(18);
            View cue=field(overlay,"cue");
            android.graphics.Bitmap image=android.graphics.Bitmap.createBitmap(320,60,android.graphics.Bitmap.Config.ARGB_8888);
            for(boolean bitmap:new boolean[]{false,true}){
                overlay.show(bitmap?"":"Visible caption",bitmap?Arrays.asList(image,image):Collections.emptyList());
                advance(100);
                assertTrue(cue.getWidth()>0&&cue.getHeight()>0);
                if(bitmap)assertEquals(2,((ViewGroup)field(overlay,"picture")).getChildCount());
                float left=cue.getX(),top=cue.getY(),x=left+cue.getWidth()/2,y=top+cue.getHeight()/2;
                swipe(overlay,x,y,x+40,y-170);advance(80);
                assertEquals(left,cue.getX(),1f);
                assertEquals(top-170,cue.getY(),2f);
            }
            int h=cue.getHeight();
            overlay.getText().setTextSize(24);
            overlay.refresh(false);advance(100);
            assertTrue("Resized bitmap group "+h+" to "+cue.getHeight(),cue.getHeight()>h);
        }
    }
    @Test public void musicFitsFullArt()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            a.set("reduceMotion",true);
            a.playQueue(Collections.singletonList(tone(true,"Melody")),0,false);
            advance(500);
            ImageView art=field(a.getSession(),"coverArt");
            assertEquals(ImageView.ScaleType.FIT_CENTER,art.getScaleType());
            assertTrue(art.getWidth()>0&&art.getHeight()>0);
            shot(a.getRoot(),"018-music");
        }
    }
    @Test public void expandingDockSwitchesPagesKeepingControls()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("theme",19);a.showLibrary();advance(380);
            for(String tab:new String[]{"Audio","Videos"}){
                View button=byDescription(a.getRoot(),tab);
                float x=button.getWidth()/2f,y=button.getHeight()/2f;
                touch(button,MotionEvent.ACTION_DOWN,x,y);
                touch(button,MotionEvent.ACTION_UP,x,y);
                advance(490);
                assertTrue(byDescription(a.getRoot(),tab).isSelected());
                assertTrue(hasLabel(a.getRoot(),"Resume last video"));
                assertTrue(hasLabel(a.getRoot(),"Library tools"));
                View dock=field(a,"navigation");
                View videos=byDescription(dock,"Videos"),audio=byDescription(dock,"Audio");
                View play=byDescription(dock,"Resume last video");
                int[] v=new int[2],m=new int[2],p=new int[2];
                videos.getLocationOnScreen(v);audio.getLocationOnScreen(m);play.getLocationOnScreen(p);
                assertTrue(v[0]<m[0]&&m[0]<p[0]);
                assertTrue("Only the active tab expands",tab.equals("Videos")?videos.getWidth()>audio.getWidth():audio.getWidth()>videos.getWidth());
                assertTrue(find(dock,tab).isShown());
                View other=find(dock,tab.equals("Audio")?"Videos":"Audio");
                assertTrue(other==null||!other.isShown());
                assertEquals(128,dock.getHeight());
                assertEquals(tab.equals("Videos")?498:482,dock.getWidth(),5);
                assertEquals(play.getHeight(),play.getWidth());
                assertEquals(96,play.getHeight());
                var picture=render(dock);
                assertEquals(0xff14201c,picture.getPixel(dock.getWidth()/2,8));
                assertEquals(0xffffffff,picture.getPixel(dock.getWidth()-64,30));
                assertEquals(0xff8fe3bf,picture.getPixel(tab.equals("Videos")?90:198,24));
                shot(dock,"013-dock-"+tab);
            }
            a.set("theme",21);a.showLibrary();advance(380);
            View dock=field(a,"navigation");
            var lilac=render(dock);
            assertTintChanged("Dock background",0xff14201c,lilac.getPixel(dock.getWidth()/2,8));
            assertTintChanged("Selected tab",0xff8fe3bf,lilac.getPixel(90,24));
        }
    }
    @Test public void mixedThemesAndReferenceGrid()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            var a=ctl.get();a.set("reduceMotion",true);
            ReflectionHelpers.setField(a,"generation",99);
            List<Entry> rows=new ArrayList<>();
            String[] folders={"Adults S01","Adults S02","Atlanta","Atlanta S02","Atlanta S03","Blade Runner 2099","Carrie","Cyberpunk Edgerunners SII","DDBA S02","FleaBag","Fool Night","Furious"};
            int[] counts={3,8,10,11,2,8,10,10,8,6,10,8};
            for(int i=0;i<folders.length;i++)for(int j=0;j<counts[i];j++){
                rows.add(new Entry("content://local/"+rows.size(),folders[i]+" S01E0"+(j+1)+".mp4",folders[i],"device:primary\nMovies/"+folders[i],false,0,40000,"MediaStore",3600000,1080));
            }
            ReflectionHelpers.setField(a,"catalog",rows);
            var colors=new HashSet<Integer>();
            for(int i=19;i<25;i++){
                a.set("theme",i);a.showLibrary();advance(100);
                assertEquals(i,a.getThemeIndex());
                assertTrue(a.getSolid());assertFalse(a.getGlass());
                assertEquals(i<22,a.getLight());
                assertNotEquals(a.getPalette().getBg(),a.getPalette().getPanel());
                colors.add(a.getPalette().getBg());
            }
            assertEquals(6,colors.size());
            a.themes();advance(300);
            var dialog=a.getDialog().getWindow().getDecorView();
            shot(dialog,"013-mixes");
            MusicTest.choose(dialog,"Mint & Ink");advance(250);
            assertEquals(19,a.getThemeIndex());
            assertEquals(0xfff3f8f4,a.getPalette().getBg());
            assertTrue(byDescription(a.getRoot(),"10 videos").isShown());
            shot(a.getRoot(),"013-reference");
            a.set("0_thumb",false);
            a.saveTime(rows.get(0),1620000,3600000);advance(30);
            a.saveTime(rows.get(rows.size()-1),1629000,3600000);
            a.showLibrary();advance(200);
            shot(a.getRoot(),"013-continue");
            assertNotNull(find(a.getRoot(),"S01E08 · 32:51 left"));
            a.set("0_folderGrid",false);a.showLibrary();advance(180);
            assertNotNull(find(a.getRoot(),"3 videos  ·  03:00:00"));
        }
    }
    @Test @Config(qualifiers="w840dp-h390dp-land-xhdpi")
    public void folderArtKeepsPhoneScaleInLandscape(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            var a=ctl.get();a.set("reduceMotion",true);
            ReflectionHelpers.setField(a,"generation",99);
            List<Entry> rows=new ArrayList<>();
            for(int i=0;i<20;i++)rows.add(new Entry("content://local/"+i,"Video.mp4","Folder "+i,"folder"+i,false));
            ReflectionHelpers.setField(a,"catalog",rows);
            a.showLibrary();advance(300);
            var covers=new ArrayList<FolderArtwork>();
            collect(a.getRoot(),covers);
            assertTrue(covers.size()>=5);
            assertTrue(covers.get(0).getWidth()<=300);
        }
    }
    @Test @Config(qualifiers="w320dp-h740dp-xhdpi")
    public void dockSupportsLargeTextAndMirrorsWithTheLibrary(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            var a=ctl.get();a.set("reduceMotion",true);
            var config=new android.content.res.Configuration(a.getResources().getConfiguration());
            config.fontScale=1.5f;
            a.getResources().updateConfiguration(config,a.getResources().getDisplayMetrics());
            a.set("language",2);
            a.showLibrary();advance(250);
            View dock=field(a,"navigation");
            assertTrue(dock.getWidth()<a.getRoot().getWidth());
            View videos=byDescription(dock,"الفيديوهات"),audio=byDescription(dock,"الصوت");
            assertTrue(videos.isSelected());assertTrue(videos.getLeft()>audio.getLeft());
            audio.performClick();advance(250);
            dock=field(a,"navigation");
            assertTrue(byDescription(dock,"الصوت").isSelected());
            assertTrue(dock.getWidth()<a.getRoot().getWidth());
        }
    }
    @Test public void textSubtitleFormatsUseMovableOverlay(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            a.set("autoRotate",false);a.set("autoSubs",false);
            a.playQueue(Collections.singletonList(tone(false,"Sample.mp4")),0,false);
            Watch w=a.getSession();
            advance(220);
            CaptionOverlay overlay=(CaptionOverlay)((kotlin.Lazy<?>)field(w,"subtitles$delegate")).getValue();
            Map<CaptionType,String> cases=new LinkedHashMap<>();
            cases.put(CaptionType.SRT,"1\n00:00:01,000 --> 00:00:04,000\nHello\n\n");
            cases.put(CaptionType.VTT,"WEBVTT\n\n00:01.000 --> 00:04.000\nHello\n\n");
            cases.put(CaptionType.SSA,"[Script Info]\nScriptType: v4.00+\n[Events]\nFormat: Layer, Start, End, Style, Text\nDialogue: 0,0:00:01.00,0:00:04.00,Default,Hello\n");
            cases.put(CaptionType.TTML,"<tt xmlns='http://www.w3.org/ns/ttml'><body><div><p begin='1s' end='4s'>Hello</p></div></body></tt>");
            for(var entry:cases.entrySet()){
                byte[] bytes=entry.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                var format=new androidx.media3.common.Format.Builder().setSampleMimeType(EngineKt.mime(entry.getKey())).build();
                var timeline=new androidx.media3.extractor.text.DefaultSubtitleParserFactory().create(format).parseToLegacySubtitle(bytes,0,bytes.length);
                w.onCues(new androidx.media3.common.text.CueGroup(timeline.getCues(2000000L),2000000L));
                advance(60);
                assertEquals(entry.getKey().name(),"Hello",overlay.getText().getText().toString());
                View cue=field(overlay,"cue");
                float x=cue.getX()+cue.getWidth()/2,y=cue.getY()+cue.getHeight()/2,top=cue.getY();
                swipe(overlay,x,y,x,y-65); advance(60);
                assertEquals(entry.getKey().name(),top-65,cue.getY(),2f);
            }
        }
    }
}
