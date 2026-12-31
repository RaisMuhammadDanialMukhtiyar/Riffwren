package dev.zoop.player;

import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.content.*;
import android.view.*;
import android.widget.ImageView;
import java.io.File;
import java.time.Duration;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowMediaMetadataRetriever;

import static org.junit.Assert.*;
import static dev.zoop.player.PlayerUiTest.fixture;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,shadows=ThumbnailTest.Retriever.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ThumbnailTest {
    // Only simulate the parts of the Android media service unavailable on the host.
    @Implements(MediaMetadataRetriever.class)
    public static class Retriever extends ShadowMediaMetadataRetriever {
        static CountDownLatch started,release,probe;
        static boolean representativeOnly;
        @Implementation protected Bitmap getScaledFrameAtTime(long us,int opt,int w,int h) {
            started.countDown();
            try{
                if(!release.await(8,TimeUnit.SECONDS) || (representativeOnly && us>=0))return null;
            }catch(InterruptedException e){Thread.currentThread().interrupt();return null;}
            return BitmapFactory.decodeFile(fixture("Frame.png"));
        }
        @Implementation protected byte[] getEmbeddedPicture(){return null;}
        @Implementation protected String extractMetadata(int key){
            probe.countDown();
            return key==MediaMetadataRetriever.METADATA_KEY_DURATION?"3000":null;
        }
    }
    private FolderRepository repo;
    @Before public void setup(){
        var app=RuntimeEnvironment.getApplication();
        repo=new FolderRepository(app,app.getSharedPreferences("zoop",0));
        Retriever.started=new CountDownLatch(2);
        Retriever.release=new CountDownLatch(0);
        Retriever.probe=new CountDownLatch(1);
        Retriever.representativeOnly=false;
    }
    @After public void cleanup(){Retriever.release.countDown();repo.close();}
    private ImageView request(String name,boolean audio){
        ImageView image=new ImageView(RuntimeEnvironment.getApplication());
        File file=new File(fixture(name)).getAbsoluteFile();
        repo.image(image,new Entry(Uri.fromFile(file).toString(),name,"Samples","test",audio),true);
        return image;
    }
    private void awaitImage(ImageView image,String why)throws Exception{
        for(int n=0;n<150 && image.getDrawable()==null;n++){
            Thread.sleep(10);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
        assertNotNull(why,image.getDrawable());
        Bitmap bitmap=((BitmapDrawable)image.getDrawable()).getBitmap();
        assertEquals(320,bitmap.getWidth());
        assertEquals(180,bitmap.getHeight());
        assertTrue(SoftwarePreviewKt.hasPicture(bitmap));
    }
    private ImageView blockVideos()throws Exception{
        Retriever.release=new CountDownLatch(1);
        var first=request("Variable-rate.mp4",false);
        request("Main10-EAC3.mkv",false);
        assertTrue("Slow readers did not start",Retriever.started.await(3,TimeUnit.SECONDS));
        return first;
    }
    @Test public void replacingRowReclaimsDecodeAndRecyclingNeverShowsStaleFrame()throws Exception{
        Retriever.started=new CountDownLatch(1);
        Retriever.release=new CountDownLatch(1);
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            var root=ctl.get().getRoot();
            var old=request("Variable-rate.mp4",false);
            root.addView(old);
            assertTrue(Retriever.started.await(3,TimeUnit.SECONDS));
            Object key=old.getTag(R.id.mediaKey);
            java.util.Map<?,?> jobs=PlayerUiTest.field(repo,"requests");
            Object decode=jobs.get(key);
            assertNotNull(decode);
            root.removeView(old);
            var replacement=request("Variable-rate.mp4",false);
            root.addView(replacement);
            assertSame(decode,jobs.get(key));
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120));
            assertSame(decode,jobs.get(key));
            Retriever.release.countDown();
            awaitImage(replacement,"Replacement did not receive the first decode");
            assertNull(old.getDrawable());
            var warm=request("Variable-rate.mp4",false);
            assertSame(((BitmapDrawable)replacement.getDrawable()).getBitmap(),((BitmapDrawable)warm.getDrawable()).getBitmap());
        }
    }
    @Test public void embeddedMp3WhenAndroidReturnsNoArt()throws Exception{
        awaitImage(request("Embedded-cover.mp3",true),"Embedded PNG cover missing");
    }
    private ImageView thumbnail(View v){
        if(v instanceof ImageView image && image.getTag(R.id.mediaKey)!=null)return image;
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++){
            ImageView found=thumbnail(g.getChildAt(i));
            if(found!=null)return found;
        }
        return null;
    }
    private File registerDocuments(){
        File mp3=new File(fixture("Embedded-cover.mp3")).getAbsoluteFile();
        var provider=new ContentProvider(){
            public boolean onCreate(){return true;}
            public String getType(Uri uri){return "audio/mpeg";}
            public android.database.Cursor query(Uri u,String[] p,String s,String[] args,String order){
                // The library requests metadata while lyrics only need ID and name.
                var rows=new android.database.MatrixCursor(p);
                var row=rows.newRow();
                for(String column:p)row.add(switch(column){
                    case "document_id" -> "42";
                    case "_display_name" -> "Test song.mp3";
                    case "mime_type" -> "audio/mpeg";
                    case "last_modified" -> 1L;
                    case "_size" -> mp3.length();
                    default -> null;
                });
                return rows;
            }
            public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
            public int delete(Uri u,String s,String[] args){throw new UnsupportedOperationException();}
            public int update(Uri u,ContentValues v,String s,String[] args){throw new UnsupportedOperationException();}
            public ParcelFileDescriptor openFile(Uri u,String mode)throws java.io.FileNotFoundException{
                return ParcelFileDescriptor.open(mp3,ParcelFileDescriptor.MODE_READ_ONLY);
            }
        };
        var info=new android.content.pm.ProviderInfo();
        info.authority="riffwren.test.documents";
        provider.attachInfo(RuntimeEnvironment.getApplication(),info);
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(info.authority,provider);
        return mp3;
    }
    @Test public void libraryDefersMetadataReadsUntilPlayerMinimizes()throws Exception{
        registerDocuments();
        var prefs=RuntimeEnvironment.getApplication().getSharedPreferences("zoop",0);
        prefs.edit().putStringSet("folders1",java.util.Set.of("content://riffwren.test.documents/tree/samples")).apply();
        repo.pauseLibrary(true);
        var listed=new LinkedBlockingQueue<Catalog>();
        repo.scan(batch->kotlin.Unit.INSTANCE,()->kotlin.Unit.INSTANCE,null,catalog->{
            listed.add(catalog);
            return kotlin.Unit.INSTANCE;
        });
        var result=listed.poll(15,TimeUnit.SECONDS);
        assertNotNull("Listing timed out",result);
        assertEquals(result.toString(),1,result.getItems().size());
        assertFalse("Background metadata competed with full-screen playback",Retriever.probe.await(500,TimeUnit.MILLISECONDS));
        repo.pauseLibrary(false);
        assertTrue("Metadata did not resume",Retriever.probe.await(3,TimeUnit.SECONDS));
    }
    @Test @Config(qualifiers="w390dp-h840dp-xhdpi")
    public void grantedDocumentCoverAppearsOnTracksArtistsAndPlayer()throws Exception{
        File mp3=registerDocuments();
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            a.set("reduceMotion",true);
            var song=new Entry("content://riffwren.test.documents/tree/samples/document/42","Test song.mp3",
                "Samples","Samples",true,1L,mp3.length(),"test",3000,0,0,"Sample artist");
            assertNotNull("Document metadata",EmbeddedArtwork.INSTANCE.read(a,Uri.parse(song.getUri()),"MP3",new android.os.CancellationSignal()));
            org.robolectric.util.ReflectionHelpers.setField(a,"generation",99);
            org.robolectric.util.ReflectionHelpers.setField(a,"catalog",java.util.List.of(song));
            a.showLibrary(); MusicTest.advance(250);
            PlayerUiTest.byDescription(a.getRoot(),"Audio").performClick(); MusicTest.advance(300);
            awaitImage(thumbnail(a.getRoot()),"Track list artwork");
            PlayerUiTest.shot(a.getRoot(),"010-tracks");
            MusicTest.choose(a.getRoot(),"Artists"); MusicTest.advance(300);
            awaitImage(thumbnail(a.getRoot()),"Artist artwork");
            a.playQueue(java.util.List.of(song),0,false); MusicTest.advance(250);
            awaitImage(PlayerUiTest.field(a.getSession(),"coverArt"),"Player artwork");
        }
    }
    @Test public void artworkIndependentOfSlowVideos()throws Exception{
        blockVideos();
        awaitImage(request("Embedded-cover.mp3",true),"Video workers blocked album art");
    }
    private Entry local(String name,boolean audio,String parent){
        File file=new File(fixture(name)).getAbsoluteFile();
        return new Entry(Uri.fromFile(file).toString(),name,parent,parent,audio,1,file.length(),"local");
    }
    private String cacheKey(Entry e){
        return (e.getAudio()?"art:0:":"v9:0:0:")+e.getUri()+"@1:"+e.getBytes();
    }
    @Test public void preparesUnopenedFoldersAndPausesDuringPlayback()throws Exception{
        var app=RuntimeEnvironment.getApplication();
        var disk=new ThumbnailCache(app);
        var files=java.util.List.of(local("Variable-rate.mp4",false,"Samples"),
            local("Embedded-cover.mp3",true,"Music"),local("Text.mp4",false,"Unopened"),
            local("QuickTime-chapters.mp4",false,"Camera"));
        repo.pauseLibrary(true);
        repo.preparePreviews(files);
        MusicTest.advance(500);
        assertEquals(2,Retriever.started.getCount());
        for(Entry e:files)assertFalse(disk.contains(cacheKey(e)));
        repo.pauseLibrary(false);
        for(int i=0;i<240&&!files.stream().allMatch(e->disk.contains(cacheKey(e)));i++){
            MusicTest.advance(30);Thread.sleep(10);
        }
        for(Entry e:files)assertNotNull(e.getName(),disk.read(cacheKey(e)));
        // A fresh repository must use the prepared thumbnails with no video decoder.
        repo.close();repo=new FolderRepository(app,app.getSharedPreferences("zoop",0));
        Retriever.release=new CountDownLatch(1);Retriever.started=new CountDownLatch(1);
        repo.preparePreviews(files);MusicTest.advance(200);
        for(Entry e:files){
            ImageView view=new ImageView(app);repo.image(view,e,true);
            awaitImage(view,"Preload didn't survive a new session");
        }
        assertEquals(1,Retriever.started.getCount());
    }
    @Test public void preloadingHonorsPrivacyPreferencesAndBackground()throws Exception{
        var app=RuntimeEnvironment.getApplication();
        var prefs=app.getSharedPreferences("zoop",0);
        var clip=local("Text.mp4",false,"Samples");
        var items=java.util.List.of(clip);
        prefs.edit().putBoolean("incognito",true).apply();
        repo.preparePreviews(items);MusicTest.advance(200);
        prefs.edit().putBoolean("incognito",false).putBoolean("0_thumb",false).apply();
        repo.preparePreviews(items);MusicTest.advance(200);
        prefs.edit().putBoolean("0_thumb",true).putBoolean("preload",false).apply();
        repo.preparePreviews(items);MusicTest.advance(200);
        prefs.edit().putBoolean("preload",true).apply();
        repo.foregroundPreviews(false);repo.preparePreviews(items);MusicTest.advance(200);
        assertFalse(new ThumbnailCache(app).contains(cacheKey(clip)));
        assertEquals(2,Retriever.started.getCount());
    }
    @Test public void diskHitsBypassBusyVideoReaders()throws Exception{
        var app=RuntimeEnvironment.getApplication();
        var clip=new Entry("content://media/external/video/media/54","Cached.mp4","Samples","test",false,42,100,"MediaStore");
        var image=new ImageView(app);
        new ThumbnailCache(app).write("v9:0:0:"+clip.getUri()+"@42:100",BitmapFactory.decodeFile(fixture("Frame.png")));
        blockVideos();
        repo.image(image,clip,true);
        awaitImage(image,"An existing preview waited behind uncached videos");
    }
    @Test public void queueReadsLibraryDiskPreviewWhileLibraryIsPaused()throws Exception{
        var app=RuntimeEnvironment.getApplication();
        var clip=new Entry("content://media/external/video/media/55","Queue.mp4","Samples","test",false,42,100,"MediaStore");
        var image=new ImageView(app);
        new ThumbnailCache(app).write("v9:0:0:"+clip.getUri()+"@42:100",BitmapFactory.decodeFile(fixture("Frame.png")));
        repo.pauseLibrary(true);
        Retriever.release=new CountDownLatch(1);
        repo.image(image,clip,false);
        awaitImage(image,"The queue tried to decode an existing library thumbnail again");
        assertEquals(2,Retriever.started.getCount());
    }
    @Test public void slowAndroidSuccessStillDisplaysAfterSoftwareTimeoutStarts()throws Exception{
        var first=blockVideos();
        var queued=request("VP9-Opus.webm",false);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(3200));
        Retriever.release.countDown();
        awaitImage(first,"Dropped a usable late frame");
        awaitImage(queued,"Queued item never got an Android attempt");
    }
    @Test public void representativeFrameWhenTimedSeeksFail()throws Exception{
        Retriever.representativeOnly=true;
        awaitImage(request("Variable-rate.mp4",false),"Android's representative frame was skipped");
    }
    @Test public void blankAutomaticCacheIsRebuilt()throws Exception{
        var file=new File(fixture("Variable-rate.mp4")).getAbsoluteFile();
        var app=RuntimeEnvironment.getApplication();
        var entry=new Entry(Uri.fromFile(file).toString(),file.getName(),"Samples","test",false,1,file.length(),"");
        Bitmap blank=Bitmap.createBitmap(320,180,Bitmap.Config.ARGB_8888);
        blank.eraseColor(Color.BLACK);
        new ThumbnailCache(app).write("v9:0:0:"+entry.getUri()+"@1:"+file.length(),blank);
        ImageView image=new ImageView(app);
        repo.image(image,entry,true);
        awaitImage(image,"Failed to rebuild empty cached image");
    }
}
