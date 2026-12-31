package dev.zoop.player;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.*;
import java.io.*;
import android.os.*;
import android.net.Uri;
import androidx.media3.common.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,manifest=Config.NONE)
public class PlaybackStartTest {
 @Before @After public void clearCodecCache(){
  androidx.media3.exoplayer.mediacodec.MediaCodecUtil.clearDecoderInfoCache();
 }
 static String fixture(String name){return new File(System.getProperty("fixtures"),name).getPath();}
 @Test public void wav() throws Exception { run(fixture("Tone.wav")); }
 @Test public void mp3() throws Exception { run(System.getProperty("mp3",fixture("Embedded-cover.mp3"))); }
 @Test public void video() throws Exception { run(fixture("Variable-rate.mp4")); }
 @Test public void matroskaMain10Eac3Discovery()throws Exception{
  PlaybackEngine engine=new PlaybackEngine(RuntimeEnvironment.getApplication(),0);
  Player player=engine.getPlayer();
  try{
   String path=fixture("Main10-EAC3.mkv");
   Entry clip=new Entry(Uri.fromFile(new File(path).getAbsoluteFile()).toString(),path,"","",false);
   engine.load(clip,0,null,CaptionType.SRT,null,0,0,false);
   for(int i=0;i<1000&&player.getCurrentTracks().getGroups().isEmpty();i++){
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10));
    Thread.sleep(5);
   }
   boolean picture=false,sound=false;
   for(Tracks.Group group:player.getCurrentTracks().getGroups()){
    Format f=group.getTrackFormat(0);
    if("video/hevc".equals(f.sampleMimeType)&&f.width==1920&&f.height==1080){
     picture=true;
     String profile=MediaExportKt.hevcInfo(f.initializationData.get(0));
     Assert.assertNotNull(profile);
     Assert.assertTrue(profile,profile.contains("Main 10")&&profile.contains("10-bit"));
    }
    if("audio/eac3".equals(f.sampleMimeType)&&f.channelCount==6)sound=true;
   }
   Assert.assertTrue("HEVC video track was not extracted",picture);
   Assert.assertTrue("EAC3 audio track was not extracted",sound);
  }finally{player.release();}
 }
 void run(String file) throws Exception {
  // Media3 loads the actual file. Stub only the missing hardware codec and feed PCM to the real gain pipeline.
  for (String mime:new String[]{"audio/mpeg","audio/mp4a-latm","video/avc"}) {
   boolean video=mime.startsWith("video");
   ShadowMediaCodec.addDecoder("c2.android."+mime.substring(6)+".decoder",new ShadowMediaCodec.CodecConfig(65536,65536,(in,out)->{ if(video)out.put(in); else {in.position(in.limit());out.put(new byte[mime.equals("audio/mpeg")?4608:2048]);}}));
   android.media.MediaFormat format=video ? android.media.MediaFormat.createVideoFormat(mime,320,180):android.media.MediaFormat.createAudioFormat(mime,44100,2);
   MediaCodecInfoBuilder.CodecCapabilitiesBuilder cb=MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(format);
   if(video)cb.setColorFormats(new int[]{19});
   ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName("c2.android."+mime.substring(6)+".decoder").setIsSoftwareOnly(true).setCapabilities(cb.build()).build());
  }

  PlaybackEngine e=new PlaybackEngine(RuntimeEnvironment.getApplication(),0);
  Player p=e.getPlayer();
  try {
   Entry entry=new Entry(Uri.fromFile(new File(file).getAbsoluteFile()).toString(),file,"","",!file.endsWith(".mp4"),0,0,"");
   e.load(entry,0,null,CaptionType.SRT,null,0,0,true);
   // Cold Robolectric codec startup can exceed 2.5 s during a simultaneous lint run.
   long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
   while(System.nanoTime()<deadline){
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10));
    Thread.sleep(5);
    if(p.getPlayerError()!=null){System.out.println("state="+p.getPlayerError().getErrorCodeName());throw p.getPlayerError();}
    if(p.getPlaybackState()==Player.STATE_ENDED || p.getCurrentPosition()>500)break;
   }
   System.out.println("state="+p.getPlaybackState()+" dur="+p.getDuration()+" pos="+p.getCurrentPosition()+" tracks="+p.getCurrentTracks().getGroups().size());
   Assert.assertTrue(p.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_AUDIO));
   if(file.endsWith(".mp4"))Assert.assertTrue(p.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_VIDEO)); Assert.assertTrue(p.getCurrentPosition()>0);
  } finally {p.release();}
 }
}
