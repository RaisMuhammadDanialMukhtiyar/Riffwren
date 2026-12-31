package dev.zoop.player;

import android.view.*;
import android.widget.*;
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
@Config(sdk=34,qualifiers="w390dp-h840dp-xhdpi",shadows=PlayerUiTest.Retriever.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class InteractionTest {
    private void tap(View host,float fraction){
        float x=host.getWidth()*fraction,y=host.getHeight()*.48f;
        touch(host,MotionEvent.ACTION_DOWN,x,y);
        touch(host,MotionEvent.ACTION_UP,x,y);
    }
    private Watch video(MainActivity a){
        a.set("autoSubs",false);
        a.playQueue(List.of(tone(false,"Sample.mp4")),0,false);
        advance(400);
        return a.getSession();
    }
    private Entry clip(String title,float ratio){
        Entry video=tone(false,title);
        return new Entry(video.getUri(),title,"Samples","test",false,1,40000,"",300000,720,0,null,ratio);
    }
    @Test @Config(qualifiers="w800dp-h355dp-land-xhdpi")
    public void shortSeekKeepsSurfaceAndCommitsOnlyOnRelease()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            Watch w=video(ctl.get());
            FrameLayout host=field(w,"host");
            TextView hud=field(w,"hudText");
            PlaybackEngine engine=field(w,"engine");
            var player=engine.getPlayer();
            for(int i=0;i<150&&!player.isCurrentMediaItemSeekable();i++){advance(20);Thread.sleep(8);}
            assertTrue(player.isCurrentMediaItemSeekable());
            View surface=field(w,"bound");assertNotNull(surface);
            var jumps=new ArrayList<Long>();
            player.addListener(new androidx.media3.common.Player.Listener(){
                @Override public void onPositionDiscontinuity(androidx.media3.common.Player.PositionInfo before,
                    androidx.media3.common.Player.PositionInfo after,int reason){
                    if(reason==androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK)jumps.add(after.positionMs);
                }
            });
            touch(host,MotionEvent.ACTION_DOWN,450,320);
            touch(host,MotionEvent.ACTION_MOVE,480,321);
            var panel=hud.getBackground();
            for(int x=481;x<=490;x++)touch(host,MotionEvent.ACTION_MOVE,x,321);
            assertSame(panel,hud.getBackground());assertTrue(jumps.isEmpty());
            long expected=field(w,"target");
            assertTrue(expected>=3000&&expected<6000);
            touch(host,MotionEvent.ACTION_UP,490,321);
            assertEquals(List.of(expected),jumps);
            touch(host,MotionEvent.ACTION_DOWN,450,320);
            touch(host,MotionEvent.ACTION_MOVE,490,321);
            touch(host,MotionEvent.ACTION_CANCEL,490,321);
            assertEquals(1,jumps.size());
            assertSame(surface,field(w,"bound"));
        }
    }
    @Test public void matchVideoUsesSelectedItemThenTrackBeforeFirstFrame(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("autoSubs",false);
            int portrait=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT;
            int landscape=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
            a.playQueue(List.of(clip("Wide.mp4",16f/9),clip("Tall.mp4",9f/16),clip("New.mp4",0)),1,false);
            Watch w=a.getSession();
            assertEquals(portrait,a.getRequestedOrientation());
            w.start(0,false);
            assertEquals(landscape,a.getRequestedOrientation());
            w.start(2,false);
            assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER,a.getRequestedOrientation());
            var format=new androidx.media3.common.Format.Builder().setSampleMimeType("video/avc")
                .setWidth(1920).setHeight(1080).setRotationDegrees(90).build();
            var group=new androidx.media3.common.Tracks.Group(new androidx.media3.common.TrackGroup(format),
                false,new int[]{androidx.media3.common.C.FORMAT_HANDLED},new boolean[]{true});
            var tracks=new androidx.media3.common.Tracks(List.of(group));
            w.onTracksChanged(tracks);
            assertEquals(portrait,a.getRequestedOrientation());
            w.onVideoSizeChanged(new androidx.media3.common.VideoSize(1920,1080));
            w.onTracksChanged(tracks);
            assertEquals("Decoder has the final dimensions",landscape,a.getRequestedOrientation());
            a.set("orientationMode",3);
            w.start(0,false);assertEquals(portrait,a.getRequestedOrientation());
            w.onVideoSizeChanged(new androidx.media3.common.VideoSize(1920,1080));
            assertEquals(portrait,a.getRequestedOrientation());
        }
    }
    @Test @Config(qualifiers="w800dp-h355dp-land-xhdpi")
    public void fivePercentStepsRememberTheExactValueAndCancelSafely()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);a.set("speed",4);
            Watch w=video(a);
            w.command(Key.RATE);advance(180);
            View dialog=a.getDialog().getWindow().getDecorView();
            byDescription(dialog,"Faster by 5%").performClick();
            assertNotNull(find(dialog,"1.05×"));
            shot(dialog,"016-speed");
            MusicTest.choose(dialog,"Done");
            assertEquals(1.05f,w.getRate(),0);
            assertEquals(1.05f,((PlaybackEngine)field(w,"engine")).getPlayer().getPlaybackParameters().speed,0);
            w.command(Key.RATE);advance(150);
            byDescription(a.getDialog().getWindow().getDecorView(),"Slower by 5%").performClick();
            a.getDialog().dismiss();
            w.start(0,false);advance(240);
            assertEquals(1.05f,w.getRate(),0);
            a.set("holdRate",135);
            FrameLayout host=field(w,"host");
            touch(host,MotionEvent.ACTION_DOWN,450,320);advance(270);
            assertEquals(1.35f,w.getEffectiveRate(),0);
            float step=10*a.getResources().getDisplayMetrics().density;
            touch(host,MotionEvent.ACTION_MOVE,450+step*.6f,320);advance(80);
            assertEquals(1.35f,w.getEffectiveRate(),0);
            touch(host,MotionEvent.ACTION_MOVE,450-step,320);advance(80);
            assertEquals(1.30f,w.getEffectiveRate(),0);
            touch(host,MotionEvent.ACTION_MOVE,450+step,320);advance(80);
            assertEquals(1.4f,w.getEffectiveRate(),0);
            touch(host,MotionEvent.ACTION_UP,450+step,320);
            assertEquals(1.4f,w.getSelectedHoldRate(),0);
            assertEquals(1.05f,w.getEffectiveRate(),0);
        }
    }
    @Test @Config(qualifiers="w800dp-h355dp-land-xhdpi")
    public void iconsOnlyIncludesPlayPauseTitleClockAndShortcuts()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);a.set("theme",11);
            Watch w=video(a);ControlDeck deck=field(w,"deck");
            a.skins();advance(150);
            MusicTest.choose(a.getDialog().getWindow().getDecorView(),"Icons only");advance(300);
            assertEquals(4,a.getPrefs().getInt("shape",0));
            Map<dev.zoop.player.Key,View> buttons=field(deck,"buttons");
            assertTrue(buttons.size()>8);
            for(View v:buttons.values())assertNull(v.getBackground());
            View strip=(View)buttons.get(Key.RATE).getParent().getParent();
            assertNull(strip.getBackground());
            assertNull(((TextView)field(deck,"status")).getBackground());
            assertNull(find(deck,"Sample.mp4").getBackground());
            shot((View)field(w,"host"),"016-icons");
            buttons.get(Key.PLAY).performClick();advance(120);
            assertTrue(w.getWantsPlay());assertNull(buttons.get(Key.PLAY).getBackground());
            a.set("shape",0);deck.rebuild();
            assertNotNull(buttons.get(Key.PLAY).getBackground());
        }
    }
    @Test @Config(qualifiers="w800dp-h355dp-land-xhdpi")
    public void captionLayoutCannotClipTheNextControlReveal()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);a.set("captionSystem",false);
            a.set("captionBottom",16);a.set("fontSize",23);
            Watch w=video(a);
            w.onVideoSizeChanged(new androidx.media3.common.VideoSize(1600,710));
            FrameLayout host=field(w,"host");
            SurfaceView movie=field(w,"direct");
            assertTrue(movie.isShown());
            // A stub decoder doesn't finish a hardware draw. Enable the real
            // SurfaceView region calculation for a frame that has been presented.
            ReflectionHelpers.setField(movie,"mDrawFinished",true);
            ControlDeck deck=field(w,"deck");
            CaptionOverlay captions=ReflectionHelpers.callInstanceMethod(w,"getSubtitles");
            SeekBar bar=field(deck,"seek");
            deck.hide();advance(200);
            captions.show("A line of dialogue",List.of());advance(180);
            TextView line=captions.getText();
            int[] at=new int[2];line.getLocationInWindow(at);
            int bottom=at[1]+line.getHeight();
            int[] rail=new int[2];bar.getLocationInWindow(rail);
            android.graphics.Region transparent=new android.graphics.Region(0,0,host.getWidth(),host.getHeight());
            host.gatherTransparentRegion(transparent);
            int y=rail[1]+bar.getHeight()/2;
            assertTrue("Fixture places a caption across the rail",at[1]<=y&&bottom>y);
            assertFalse(transparent.contains(host.getWidth()/2,y));
            assertFalse("Left end of rail cut out by last subtitle layout "+transparent,
                transparent.contains(rail[0]+40,y));
            assertFalse("Right end of rail cut out by last subtitle layout",
                transparent.contains(rail[0]+bar.getWidth()-40,y));
            tap(host,.5f);advance(200);
            assertTrue(deck.isShown());
            line.getLocationInWindow(at);
            assertTrue("Default subtitles clear the seek bar",at[1]+line.getHeight()<=rail[1]);
            shot(host,"016-controls");
            deck.hide();advance(200);
            line.getLocationInWindow(at);
            assertEquals(bottom,at[1]+line.getHeight());
            captions.clear();advance(120);
            transparent.set(0,0,host.getWidth(),host.getHeight());
            host.gatherTransparentRegion(transparent);
            assertFalse("Controls can also appear between subtitles",transparent.contains(host.getWidth()/2,y));
        }
    }
    @Test @Config(qualifiers="w800dp-h355dp-land-xhdpi")
    public void videoQueueDragAndRemoveKeepCurrentItemAndScrollPanel()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);a.set("autoSubs",false);
            var clips=List.of(clip("Evening walk.mp4",1.7f),clip("Light on the water.mp4",1.7f),
                clip("The old lighthouse and the long road home.mp4",1.7f),clip("Blue hour.mp4",1.7f));
            a.playQueue(clips,1,false);advance(350);
            Watch w=a.getSession();w.command(Key.QUEUE);advance(250);
            View dialog=a.getDialog().getWindow().getDecorView();
            shot(dialog,"016-queue");
            assertNotNull(find(dialog,"2 / 4"));
            View handle=byDescription(dialog,"Reorder");
            QueueList list=(QueueList)handle.getParent().getParent();
            assertEquals(0,list.getFirstVisiblePosition());
            float x=handle.getWidth()/2f,y=list.getChildAt(0).getHeight()/2f;
            float y2=list.getChildAt(2).getTop()+10;
            touch(list,MotionEvent.ACTION_DOWN,x,y);touch(list,MotionEvent.ACTION_MOVE,x,y2);
            touch(list,MotionEvent.ACTION_CANCEL,x,y2);
            assertEquals(clips,w.getQueue());
            touch(list,MotionEvent.ACTION_DOWN,x,y);touch(list,MotionEvent.ACTION_MOVE,x,y2);
            touch(list,MotionEvent.ACTION_UP,x,y2);advance(180);
            assertSame(clips.get(0),w.getQueue().get(2));
            assertSame(clips.get(1),w.getNow());
            assertNotNull(find(dialog,"1 / 4"));
            byDescription(dialog,"Remove from queue · Evening walk").performClick();advance(150);
            assertSame(dialog,a.getDialog().getWindow().getDecorView());
            assertEquals(3,w.getQueue().size());assertNotNull(find(dialog,"1 / 3"));
            assertSame(clips.get(1),w.getNow());
            assertFalse(w.getWantsPlay());
            byDescription(dialog,"Queue actions · Light on the water").performClick();advance(150);
            View menu=a.getDialog().getWindow().getDecorView();
            assertNotNull(find(menu,"Move down"));
            assertNull(find(menu,"Remove from queue"));
        }
    }
    @Test public void videoOwnsSettingsAndDockHitAreasUntilMinimized(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            a.set("reduceMotion",true);
            View root=a.getRoot();
            advance(300);
            View gear=byDescription(root,"Settings"),music=byDescription(root,"Audio");
            int[] top=new int[2],bottom=new int[2];
            gear.getLocationInWindow(top);music.getLocationInWindow(bottom);
            Watch w=video(a);
            ControlDeck deck=field(w,"deck");
            assertFalse(gear.isShown());assertFalse(music.isShown());
            for(boolean safe:new boolean[]{true,false}){
                a.set("edgeSafe",safe);
                for(int[] point:new int[][]{{top[0]+gear.getWidth()-2,top[1]+gear.getHeight()/2},
                        {bottom[0]+music.getWidth()/2,bottom[1]+music.getHeight()-2},
                        {root.getWidth()-1,root.getHeight()/3},{root.getWidth()/2,root.getHeight()-1}}){
                    deck.hide();advance(300);
                    touch(root,MotionEvent.ACTION_DOWN,point[0],point[1]);
                    touch(root,MotionEvent.ACTION_UP,point[0],point[1]);advance(350);
                    assertNull(field(a,"settingsHost"));
                    assertEquals(0,(int)field(a,"role"));
                    assertSame(w,a.getSession());assertTrue(w.getFull());
                }
            }
            w.back();advance(300);assertTrue(gear.isShown());assertTrue(music.isShown());
            gear.performClick();assertNotNull(field(a,"settingsHost"));
        }
    }
    @Test public void hiddenControlsRespondOnFirstTapAndKeepDoubleTap(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            Watch w=video(a);
            View host=field(w,"host");
            ControlDeck deck=field(w,"deck");
            deck.hide();advance(180);
            tap(host,.5f);
            assertTrue("No double-tap delay on reveal",deck.isShown());
            assertEquals(1f,deck.getAlpha(),0f);
            advance(60);tap(host,.5f);
            assertTrue(w.getWantsPlay());
            advance(400);assertTrue(deck.isShown());
            deck.hide();advance(180);
            tap(host,.8f);advance(60);tap(host,.8f);advance(350);
            assertTrue("Side taps must not leave controls missing",deck.isShown());
            assertTrue(w.getPosition()>=9000);
        }
    }
    @Test @Config(qualifiers="w840dp-h390dp-land-xhdpi")
    public void tapDuringFadeAndAfterHoldIsNotLost(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            Watch w=video(ctl.get());
            View host=field(w,"host");
            ControlDeck deck=field(w,"deck");
            deck.hide();advance(22);tap(host,.5f);advance(500);
            assertTrue(deck.isShown());assertEquals(1f,deck.getAlpha(),0f);
            touch(host,MotionEvent.ACTION_DOWN,420,340);advance(245);
            touch(host,MotionEvent.ACTION_CANCEL,420,340);
            tap(host,.5f);advance(200);
            assertTrue(deck.isShown());assertEquals(1f,deck.getAlpha(),0f);
            assertNotEquals(View.VISIBLE,((View)field(w,"speedReadout")).getVisibility());
            deck.lock();tap(host,.5f);advance(400);
            assertTrue(deck.getLocked());assertTrue(byDescription(deck,"Unlock").isShown());
        }
    }
    @Test public void metadataAndPlayerReturnPreserveTheFileList(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            ReflectionHelpers.setField(a,"generation",99);
            Entry clip=tone(false,"Clip.mp4");
            ReflectionHelpers.setField(a,"catalog",List.of(clip));
            ReflectionHelpers.setField(a,"folder",clip.getParent());
            a.showLibrary();advance(300);
            ListView list=field(a,"grid");
            View tile=find(list,"Clip");
            assertNotNull(tile);
            Entry updated=new Entry(clip.getUri(),clip.getName(),clip.getFolder(),clip.getParent(),false,
                clip.getModified(),clip.getBytes(),clip.getSource(),91000,720);
            ReflectionHelpers.setField(a,"catalog",List.of(updated));
            ReflectionHelpers.callInstanceMethod(a,"renderList");advance(180);
            assertSame(list,field(a,"grid"));assertSame(tile,find(list,"Clip"));
            assertTrue(((TextView)find(list,"01:31 · 720p")).isShown());
            video(a).back();advance(350);
            assertSame(list,field(a,"grid"));assertSame(tile,find(list,"Clip"));
        }
    }
    @Test public void everyThemeHasASelectablePreview()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            a.themes();advance(250);
            View dialog=a.getDialog().getWindow().getDecorView();
            int selected=0;
            for(Palette p:UiKt.getPalettes()){
                View title=find(dialog,p.getName());
                assertNotNull(p.getName(),title);
                ViewGroup card=(ViewGroup)title.getParent().getParent();
                assertTrue(p.getName(),card.isClickable()&&card.isFocusable());
                assertNotNull(p.getName(),card.getContentDescription());
                assertTrue(p.getName()+" has a full touch target",card.getHeight()>=a.getResources().getDisplayMetrics().density*48);
                assertTrue(p.getName()+" label fits",title.getBottom()<=card.getHeight());
                if(card.isSelected())selected++;
            }
            assertEquals(1,selected);
            shot(dialog,"016-themes");
            MusicTest.choose(dialog,"Ocean");advance(250);
            assertEquals(2,a.getThemeIndex());
            a.skins();shot(a.getDialog().getWindow().getDecorView(),"016-player-themes");
            MusicTest.choose(a.getDialog().getWindow().getDecorView(),"Iris");
            assertEquals(2,a.getSkinIndex());
            a.skins();MusicTest.choose(a.getDialog().getWindow().getDecorView(),"Theme default");
            assertEquals(a.getAccent(),a.getGlow());
        }
    }
    @Test public void singleFolderColorWorksAcrossShapesThemesAndMediaTypes()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            ReflectionHelpers.setField(a,"generation",99);
            List<Entry> rows=new ArrayList<>();
            for(String folder:List.of("Camera","Downloads","Travel","Family","Films","Concerts")){
                for(boolean audio:new boolean[]{true,false}){
                    rows.add(new Entry("content://test/"+rows.size(),"Clip",folder,folder,audio));
                }
            }
            ReflectionHelpers.setField(a,"catalog",rows);
            a.showLibrary();advance(240);
            a.themes();MusicTest.choose(a.getDialog().getWindow().getDecorView(),"Folder color");
            View picker=a.getDialog().getWindow().getDecorView();
            shot(picker,"016-folders");
            MusicTest.choose(picker,"Pure Mint");advance(250);
            assertEquals(FolderColor.MINT.ordinal(),a.getPrefs().getInt("folderColor",-1));
            shot(a.getRoot(),"016-uniform");
            for(int theme:new int[]{10,11,19}){
                a.set("theme",theme);
                for(int shape:new int[]{0,1}){
                    a.set("folderStyle",shape);a.showLibrary();advance(150);
                    LibraryStyle style=field(a,"libraryStyle");
                    assertEquals(1,style.getFolders().length);
                    assertEquals(FolderColor.MINT.getFill(),style.getFolders()[0].getFront());
                    assertEquals(6,verifyTints(a.getRoot(),FolderColor.MINT.getFill()));
                }
            }
            byDescription(a.getRoot(),"Audio").performClick();advance(100);
            MusicTest.choose(a.getRoot(),"Folders");advance(200);
            assertEquals(6,verifyTints(a.getRoot(),FolderColor.MINT.getFill()));
            a.themes();MusicTest.choose(a.getDialog().getWindow().getDecorView(),"Folder color");
            MusicTest.choose(a.getDialog().getWindow().getDecorView(),"Multicolor");advance(150);
            LibraryStyle style=field(a,"libraryStyle");assertEquals(4,style.getFolders().length);
        }
    }
    private int verifyTints(View v,int tint){
        if(v instanceof FolderArtwork && v.isShown()){
            android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(v.getWidth(),v.getHeight(),android.graphics.Bitmap.Config.ARGB_8888);
            v.draw(new android.graphics.Canvas(b));
            assertEquals(tint,b.getPixel(v.getWidth()/2,v.getHeight()*2/3));
            return 1;
        }
        int count=0;
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)count+=verifyTints(g.getChildAt(i),tint);
        return count;
    }
}
