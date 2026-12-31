package dev.zoop.player;

import static dev.zoop.player.PlayerUiTest.*;
import static dev.zoop.player.MusicTest.advance;
import static dev.zoop.player.MusicTest.choose;
import static org.junit.Assert.*;
import android.content.pm.ActivityInfo;
import android.graphics.*;
import android.text.*;
import android.text.style.StyleSpan;
import android.view.*;
import android.widget.*;
import androidx.media3.common.C;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w390dp-h840dp-xhdpi",shadows=PlayerUiTest.Retriever.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class V9Test {
    static View page(MainActivity a){return field(a,"settingsHost");}
    static void page(MainActivity a,String title){
        a.settings(); choose(page(a),title); advance(50);
    }
    static void select(MainActivity a,String name,String option){
        choose(page(a),name);choose(a.getDialog().getWindow().getDecorView(),option);
    }
    static void flip(MainActivity a,String name,String key){
        Switch view=(Switch)find(page(a),name);
        assertNotNull(name,view);
        boolean old=view.isChecked();
        view.performClick();
        assertEquals(name,!old,view.isChecked());
        assertEquals(name,!old,a.getPrefs().getBoolean(key,old));
    }
    static void adjust(MainActivity a,String name,int progress){
        SeekBar bar=(SeekBar)byDescription(page(a),name);
        SeekBar.OnSeekBarChangeListener listener=field(bar,"mOnSeekBarChangeListener");
        listener.onProgressChanged(bar,progress,true);
    }
    @Test public void settingsAndReopen()throws Exception{
        Map<String,?> prefs;
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            a.settings();shot(a.getRoot(),"019-settings");
            page(a,"Video playback");
            select(a,"Screen orientation","Portrait");
            flip(a,"Automatic picture in picture","autoPip");
            flip(a,"Remember brightness","rememberBrightness");
            flip(a,"Remember background play changes","rememberBackground");
            flip(a,"Remember speed per video","rememberSpeed");
            flip(a,"Remember aspect ratio","rememberRatio");
            flip(a,"Remember audio and subtitle tracks","rememberTracks");
            flip(a,"Tunneled playback when supported","tunneling");
            select(a,"Video decoder","HW+");
            select(a,"Screenshot name","Riffwren and date");select(a,"Screenshot format","JPEG");
            assertEquals(2,a.getPrefs().getInt("decoder",-1));
            assertEquals(3,a.getPrefs().getInt("orientationMode",-1));
            page(a,"Gestures and controls");
            flip(a,"Swipe horizontally to seek","seekSwipe");
            flip(a,"Swipe left side for brightness","brightnessSwipe");
            flip(a,"Swipe right side for volume","volumeSwipe");
            flip(a,"Show clock","showClock");
            flip(a,"Show battery percentage","showBattery");
            adjust(a,"Fast forward and rewind",14);adjust(a,"Controller timeout",4);
            assertEquals(15,a.getPrefs().getInt("skipSeconds",0));
            assertEquals(6,a.getPrefs().getInt("hideTicks",0));
            shot(a.getRoot(),"019-gestures");
            page(a,"Subtitles");
            flip(a,"Show subtitles by default","showSubs");
            flip(a,"Use embedded text styles","embeddedStyles");
            select(a,"Subtitle font","Monospace");select(a,"Text colour","Mint");
            a.set("fontSize",31);choose(page(a),"Reset subtitle size");
            assertEquals(18,a.getPrefs().getInt("fontSize",0));
            choose(page(a),"Android caption preferences");
            assertEquals(android.provider.Settings.ACTION_CAPTIONING_SETTINGS,Shadows.shadowOf(a).getNextStartedActivity().getAction());
            page(a,"Library management");
            flip(a,"Record video watch history","watchHistory");
            flip(a,"Mark last played media","markLast");adjust(a,"Mark new media",2);
            page(a,"Thumbnails and cache");
            select(a,"Video thumbnail frame","Middle of video");
            choose(page(a),"Clear thumbnail cache");
            assertEquals(1,a.getPrefs().getInt("previewEpoch",0));
            flip(a,"Show video thumbnails","0_thumb");flip(a,"Show music artwork","1_thumb");
            page(a,"Appearance and themes");
            flip(a,"Show Audio tab","showMusic");flip(a,"Show resume button","resumeButton");
            flip(a,"Show recently played shortcuts","showRecent");
            choose(page(a),"Player themes");choose(a.getDialog().getWindow().getDecorView(),"Material You");
            assertEquals(a.getColor(android.R.color.system_accent1_200),a.getGlow());
            assertEquals(View.GONE,byDescription(a.getRoot(),"Audio").getVisibility());
            assertEquals(View.GONE,((View)byDescription(a.getRoot(),"Resume last video").getParent()).getVisibility());
            assertTrue(a.getPrefs().edit().commit());prefs=new HashMap<>(a.getPrefs().getAll());
        }
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            for(var e:prefs.entrySet())assertEquals(e.getKey(),e.getValue(),a.getPrefs().getAll().get(e.getKey()));
            assertFalse(PreferencesKt.getHasStatus(a));
            assertEquals(2,PreferencesKt.getNewDays(a));
            assertEquals(15,PreferencesKt.getSkipSeconds(a));
            assertEquals(3,a.getPrefs().getInt("previewMode",0));
            Exports exports=a.getExports();
            assertEquals(ShotFormat.JPEG,ExportChecks.shotFormat(exports));
            assertTrue(ExportChecks.shotName(exports, tone(false,"movie.mp4"),3000).startsWith("Riffwren-"));
        }
    }
    @Test public void videoDefaultsAndTracks()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();Entry e=tone(false,"Trial.mp4");
            a.set("watch:track3:"+e.getUri(),-2);a.set("watch:speed:"+e.getUri(),8);
            a.set("speed",5);a.set("ratio",2);a.set("videoBrightness",43);a.set("rememberBrightness",true);
            a.set("skipSeconds",15);a.set("orientationMode",3);a.set("tunneling",true);
            a.playQueue(List.of(e),0,false);advance(500);
            Watch w=a.getSession();PlaybackEngine engine=field(w,"engine");
            w.onVideoSizeChanged(new androidx.media3.common.VideoSize(1920,1080));
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,a.getRequestedOrientation());
            assertEquals(.43f,a.getWindow().getAttributes().screenBrightness,.001);
            assertEquals(2f,w.getRate(),.001);assertEquals(2,(int)field(w,"ratio"));
            assertTrue(engine.getPlayer().getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT));
            androidx.media3.exoplayer.trackselection.DefaultTrackSelector selector=field(engine,"selector");
            assertFalse("Saved 2x playback needs processed audio",selector.getParameters().tunnelingEnabled);
            a.set("rememberTracks",false);a.set("rememberSpeed",false);a.set("rememberRatio",false);
            a.set("rememberBrightness",false);a.set("orientationMode",4);
            w.start(0,false);advance(350);
            w.onVideoSizeChanged(new androidx.media3.common.VideoSize(1080,1920));
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,a.getRequestedOrientation());
            assertEquals(1.25f,w.getRate(),.001);assertEquals(0,(int)field(w,"ratio"));
            assertEquals(-1f,a.getWindow().getAttributes().screenBrightness,.001);
            assertFalse(engine.getPlayer().getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT));
            a.set("showSubs",false);w.start(0,false);advance(300);
            assertTrue(engine.getPlayer().getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT));
            for(int i=0;i<60&&!engine.getPlayer().isCurrentMediaItemSeekable();i++){Thread.sleep(20);advance(40);}
            w.remote("forward");assertEquals(15000,w.getPosition());
            w.remote("rewind");assertEquals(0,w.getPosition());
            assertEquals(8,a.getPrefs().getInt("watch:speed:"+e.getUri(),0));
        }
    }
    @Test public void libraryHistoryAndExclusions()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            Entry e=tone(false,"Movie.mp4");
            a.set("watchHistory",false);a.saveTime(e,12000,90000);
            assertFalse(a.getPrefs().contains("seen:"+e.getUri()));assertEquals(12000,a.resumeAt(e));
            a.set("watchHistory",true);a.saveTime(e,13000,90000);
            assertTrue(a.getPrefs().contains("seen:"+e.getUri()));
            ReflectionHelpers.setField(a,"generation",99);
            ReflectionHelpers.setField(a,"catalog",List.of(e));a.showLibrary();advance(200);
            page(a,"Library management");choose(page(a),"Manage excluded folders");
            choose(a.getDialog().getWindow().getDecorView(),"Samples");
            assertFalse(a.getCollections().visible(e));
            choose(a.getDialog().getWindow().getDecorView(),"Samples");
            assertTrue(a.getCollections().visible(e));
        }
    }
    @Test public void independentGesturesAndLegacyPreferences()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("autoRotate",false);a.set("swipe",false);a.set("status",false);
            assertEquals(2,PreferencesKt.getOrientationMode(a));assertFalse(PreferencesKt.getHasStatus(a));
            a.set("showClock",true);assertTrue(PreferencesKt.getShowClock(a));assertFalse(PreferencesKt.getShowBattery(a));
            a.set("rememberBrightness",true);a.set("videoBrightness",52);a.set("rememberBackground",false);
            a.playQueue(List.of(tone(false,"Gestures.mp4")),0,false);advance(400);
            Watch w=a.getSession();FrameLayout host=field(w,"host");
            android.media.AudioManager audio=a.getSystemService(android.media.AudioManager.class);
            int stream=android.media.AudioManager.STREAM_MUSIC;
            int volume=audio.getStreamVolume(stream);
            swipe(host,150,650,150,950);swipe(host,640,650,640,950);
            assertEquals(52,a.getPrefs().getInt("videoBrightness",0));
            assertEquals(volume,audio.getStreamVolume(stream));
            swipe(host,210,550,430,550);assertEquals(0,w.getPosition());
            a.set("brightnessSwipe",true);swipe(host,150,650,150,950);
            assertTrue(a.getPrefs().getInt("videoBrightness",0)<52);
            assertEquals(volume,audio.getStreamVolume(stream));
            a.set("seekSwipe",true);swipe(host,210,550,430,550);
            assertTrue(w.getPosition()>0);
            w.command(Key.BACKGROUND);assertFalse(a.getPrefs().contains("background"));
            assertTrue((boolean)field(w,"videoBackgroundOverride"));
            w.command(Key.BACKGROUND);a.set("rememberBackground",true);w.command(Key.BACKGROUND);
            assertTrue(a.getPrefs().getBoolean("background",false));
            w.command(Key.BACKGROUND);
        }
    }
    @Test public void playbackTimeoutAndAutoPip()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);a.set("hideTicks",3);
            Shadows.shadowOf(a.getPackageManager()).setSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE,true);
            a.playQueue(List.of(tone(false,"Playback.mp4")),0,false);advance(250);
            Watch w=a.getSession();ControlDeck deck=field(w,"deck");
            a.set("autoPip",true);w.autoPip();assertFalse(a.isInPictureInPictureMode());
            PlaybackEngine engine=field(w,"engine");
            var player=engine.getPlayer();
            for(int i=0;i<250&&player.getPlaybackState()!=androidx.media3.common.Player.STATE_READY;i++){
                advance(10);Thread.sleep(10);
            }
            assertEquals(androidx.media3.common.Player.STATE_READY,player.getPlaybackState());
            // Keep the mock sink from consuming the entire file and revealing the
            // controls at end-of-stream as the UI clock advances through the timeout.
            var playback=Shadows.shadowOf(player.getPlaybackLooper());
            playback.pause();
            try{
                w.toggle();
                assertTrue("Player ready",w.isPlaying());deck.reveal();advance(800);
                assertEquals(View.VISIBLE,deck.getVisibility());advance(950);
                assertTrue(w.isPlaying());
                assertEquals(View.INVISIBLE,deck.getVisibility());
                a.set("autoPip",false);ReflectionHelpers.callInstanceMethod(a,"onUserLeaveHint");assertFalse(a.isInPictureInPictureMode());
                a.set("autoPip",true);ReflectionHelpers.callInstanceMethod(a,"onUserLeaveHint");assertTrue(a.isInPictureInPictureMode());
            }finally{playback.unPause();}
        }
    }
    @Test public void libraryBadgesAndShortcuts(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            Entry played=tone(false,"Played.mp4");
            Entry fresh=new Entry("content://test/recent","Recent.mp4","Samples","test",false,5,1000,"MediaStore",60000,1080,System.currentTimeMillis()-3*86400000L);
            ReflectionHelpers.setField(a,"generation",99);ReflectionHelpers.setField(a,"catalog",List.of(played,fresh));
            a.set("newDays",7);
            a.saveTime(played,9000,60000);a.showLibrary();advance(250);
            assertNotNull(find(a.getRoot(),"Continue watching"));
            a.set("showRecent",false);a.showLibrary();advance(250);assertNull(find(a.getRoot(),"Continue watching"));
            ReflectionHelpers.setField(a,"folder","test");a.showLibrary();advance(250);
            assertTrue(contains(a.getRoot(),"LAST"));assertTrue(contains(a.getRoot(),"NEW"));
            a.set("markLast",false);a.set("newDays",2);a.showLibrary();advance(200);
            assertFalse(contains(a.getRoot(),"LAST"));assertFalse(contains(a.getRoot(),"NEW"));
        }
    }
    static boolean contains(View view,String word){
        if(view instanceof TextView text)return text.getText().toString().contains(word);
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++)if(contains(group.getChildAt(i),word))return true;
        return false;
    }
    @Test public void stillFiles()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();Entry e=tone(false,"Frame.mp4");Exports exports=a.getExports();
            for(int i=0;i<3;i++){
                a.set("shotName",i);a.set("shotFormat",i);ShotFormat format=ExportChecks.shotFormat(exports);
                String name=ExportChecks.shotName(exports, e,1234);
                assertTrue(i==0?name.equals("Frame-frame-1234"):i==1?name.startsWith("Frame-"):name.startsWith("Riffwren-"));
                java.io.File out=new java.io.File(a.getCacheDir(),name+"."+format.getExt());
                try(java.io.FileOutputStream stream=new java.io.FileOutputStream(out)){
                    MediaExportKt.saveFrame(a,e,1234,stream.getFD(),format.getCodec());
                }
                BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
                BitmapFactory.decodeFile(out.getPath(),bounds);assertEquals(format.getMime(),bounds.outMimeType);assertTrue(bounds.outWidth>0);
            }
        }
    }
    @Test public void styleAndFramePolicy(){
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("captionSystem",false);a.set("captionFamily",2);a.set("captionColor",2);
            a.playQueue(List.of(tone(false,"S.mp4")),0,false);advance(300);
            Watch w=a.getSession();
            SpannableString text=new SpannableString("test");
            text.setSpan(new StyleSpan(Typeface.ITALIC),0,4,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            CueGroup group=new CueGroup(List.of(new Cue.Builder().setText(text).build()),1000);
            TextView view=ReflectionHelpers.callInstanceMethod(w,"getCaption");
            a.set("embeddedStyles",true);w.onCues(group);
            assertEquals(1,((Spanned)view.getText()).getSpans(0,4,StyleSpan.class).length);
            a.set("embeddedStyles",false);w.onCues(group);
            assertEquals(0,((Spanned)view.getText()).getSpans(0,4,StyleSpan.class).length);
            assertEquals(0xff82f5d1,view.getCurrentTextColor());
            assertEquals(3000,SoftwarePreviewKt.previewTime(60000,0));assertEquals(0,SoftwarePreviewKt.previewTime(60000,1));
            assertEquals(6000,SoftwarePreviewKt.previewTime(60000,2));assertEquals(30000,SoftwarePreviewKt.previewTime(60000,3));
            Bitmap image=Bitmap.createBitmap(64,48,Bitmap.Config.ARGB_8888);image.eraseColor(Color.BLACK);
            assertFalse(SoftwarePreviewKt.hasPicture(image));image.eraseColor(Color.GREEN);assertTrue(SoftwarePreviewKt.hasPicture(image));
            ThumbnailCache disk=new ThumbnailCache(a);disk.write("v9",image);
            assertNotNull(new ThumbnailCache(a).read("v9"));disk.clear();assertNull(disk.read("v9"));
        }
    }
}
