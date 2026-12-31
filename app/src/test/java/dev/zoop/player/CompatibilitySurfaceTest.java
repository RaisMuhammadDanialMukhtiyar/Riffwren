package dev.zoop.player;
import android.graphics.SurfaceTexture;
import android.view.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.videolan.libvlc.AWindow;
import org.videolan.libvlc.interfaces.IVLCVout;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class CompatibilitySurfaceTest {
    private TextureView available(){
        TextureView view=new TextureView(RuntimeEnvironment.getApplication());
        view.setSurfaceTexture(new SurfaceTexture(false));
        Assert.assertTrue(view.isAvailable());
        return view;
    }
    @Test public void liveVideoAndSubtitleTexturesReproduce016(){
        AWindow window=new AWindow(null);
        window.setVideoView(available());
        window.setSubtitlesView(available());
        try {
            IllegalArgumentException error=Assert.assertThrows(IllegalArgumentException.class,window::attachViews);
            Assert.assertEquals("invalid state",error.getMessage());
        }finally{window.detachViews();}
    }
    @Test public void originalSingleSurface(){
        AWindow window=new AWindow(null);
        window.setVideoView(available());
        window.attachViews();
        Assert.assertTrue(window.areViewsAttached());
        window.detachViews();
    }
    @Test public void newOutputAttachesOnceWithOrWithoutSubtitles(){
        AWindow window=new AWindow(null);
        int[] starts={0};
        window.addCallback(new IVLCVout.Callback(){
            public void onSurfacesCreated(IVLCVout out){starts[0]++;}
            public void onSurfacesDestroyed(IVLCVout out){}
        });
        CompatibilityOutput output=new CompatibilityOutput();
        for(TextureView cc:new TextureView[]{available(),null,new TextureView(RuntimeEnvironment.getApplication()),available()}){
            int before=starts[0];
            output.attach(window,available(),cc,(out,w,h,vw,vh,num,den)->{});
            Assert.assertTrue(window.areViewsAttached());
            Assert.assertEquals(before+1,starts[0]);
            if(cc!=null&&cc.isAvailable())
                Assert.assertNotNull(org.robolectric.util.ReflectionHelpers.getField(output,"caption"));
            output.detach(window);
            Assert.assertFalse(window.areViewsAttached());
        }
    }
    @Test public void subtitleTextureReadyAfterVideoGetsSeparateOutput(){
        AWindow window=new AWindow(null);
        var output=new CompatibilityOutput();
        var video=available();
        var captions=new TextureView(RuntimeEnvironment.getApplication());
        try{
            output.attach(window,video,captions,(out,w,h,vw,vh,num,den)->{});
            Assert.assertTrue(window.areViewsAttached());
            captions.setSurfaceTexture(new SurfaceTexture(false));
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(250));
            Surface surface=org.robolectric.util.ReflectionHelpers.getField(output,"caption");
            Assert.assertNotNull("Subtitle surface never recovered after a slow layout",surface);
            Assert.assertTrue(surface.isValid());
            output.detach(window);
            Assert.assertFalse(surface.isValid());
        }finally{
            output.detach(window);
            video.getSurfaceTexture().release();captions.getSurfaceTexture().release();
        }
    }
    @Test public void offscreenPreviewCanAttach(){
        SurfaceTexture texture=new SurfaceTexture(false);
        texture.setDefaultBufferSize(384,216);
        Surface surface=new Surface(texture);
        AWindow window=new AWindow(null);
        try{
            window.setVideoSurface(surface,null);
            window.attachViews();
            Assert.assertTrue(window.areViewsAttached());
            window.setWindowSize(384,216);
        }finally{
            window.detachViews();
            surface.release();
            texture.release();
        }
    }
}
