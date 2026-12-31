package dev.zoop.player;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.*;
import java.io.*;
import android.os.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import android.media.MediaMetadataRetriever;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w390dp-h840dp-xhdpi",shadows=PlayerUiTest.Retriever.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PlayerUiTest {
 static void touch(View v,int action,float x,float y){
  long t=SystemClock.uptimeMillis();
  MotionEvent e=MotionEvent.obtain(t,t,action,x,y,0);
  try{v.dispatchTouchEvent(e);}finally{e.recycle();}
 }
 static void swipe(View v,float x,float y,float toX,float toY){
  touch(v,MotionEvent.ACTION_DOWN,x,y);
  for(int i=1;i<=6;i++){
   touch(v,MotionEvent.ACTION_MOVE,x+(toX-x)*i/6,y+(toY-y)*i/6);
   Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(22));
  }
  touch(v,MotionEvent.ACTION_UP,toX,toY);
 }
 static <T> T field(Object owner,String name){return org.robolectric.util.ReflectionHelpers.getField(owner,name);}
 static View byDescription(View v,String label){
  if(label.equals(v.getContentDescription()))return v;
  if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++){
   View found=byDescription(g.getChildAt(i),label);
   if(found!=null)return found;
  }
  return null;
 }
 static boolean hasLabel(View v,String label){
  if(label.equals(v.getContentDescription()))return true;
  if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)if(hasLabel(g.getChildAt(i),label))return true;
  return false;
 }
 @Test public void foldersAndChrome() throws Exception {
  try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctl.get();
   a.set("reduceMotion",true);
   org.robolectric.util.ReflectionHelpers.setField(a,"generation",99);
   java.util.List<Entry> items=new java.util.ArrayList<>();
   for(String dir:new String[]{"Mountains","Camera","Movies","Coast","Travel","Showreels","Home videos","Orchard","Festivals","Diving","Downloads","Family","Friends","Studio","Shorts","Edits","Clips","Ski trips","Cities","Weddings","Sketches"}){
    for(int j=0;j<=dir.length()%5;j++)items.add(new Entry("content://unavailable.provider/"+items.size(),"Clip "+items.size()+".mp4",dir,"device:primary\nMovies/"+dir,false,0L,4000000L,"MediaStore",60000L*(j+1),1080));
   }
   org.robolectric.util.ReflectionHelpers.setField(a,"catalog",items);
   for(int i=0;i<3;i++)a.saveTime(items.get(i),15000+i*10000,60000);
   a.showLibrary();
   shot(a.getRoot(),"folders");
   Assert.assertNotNull(find(a.getRoot(),"Continue watching"));
   Assert.assertNull(find(a.getRoot(),"Playlists"));
   Assert.assertNull(find(a.getRoot(),"Favourites"));
   ListView list=field(a,"grid");
   Assert.assertTrue(hasLabel(a.getRoot(),"Library tools"));
   Assert.assertFalse(hasLabel(a.getRoot(),"Refresh now"));
   Assert.assertEquals("21 folders in three columns",7,list.getCount()-list.getHeaderViewsCount()-list.getFooterViewsCount());
   byDescription(a.getRoot(),"Library tools").performClick();
   PopupWindow popup=Shadows.shadowOf(a.getApplication()).getLatestPopupWindow();
   Assert.assertTrue(popup.isShowing());
   shot(popup.getContentView(),"libraryTools");
   for(String action:new String[]{"Refresh","Add folder","Collections","More","Grid view","List view","Favorites"})
    Assert.assertNotNull(action,find(popup.getContentView(),action));
   popup.dismiss();
   swipe(list,245,1100,245,390);
   shot(a.getRoot(),"scrolled");
   Assert.assertTrue("Folder list scrolled",list.canScrollVertically(-1));
   Assert.assertTrue("Dock stays available",byDescription(a.getRoot(),"Audio").isShown());
   swipe(list,245,370,245,780);
   Assert.assertFalse((Boolean)field(a,"compact"));
   a.set("0_folderGrid",false);a.showLibrary();
   shot(a.getRoot(),"folderList");
   // Folder tiles handle the press, their labels are not separate actions.
   View camera=find(a.getRoot(),"Camera");
   if(camera!=null)((View)camera.getParent().getParent()).performClick();
   shot(a.getRoot(),"files");
   Assert.assertFalse(hasLabel(a.getRoot(),"Star"));
   TextView clip=(TextView)find(a.getRoot(),"Clip 5");
   Assert.assertNotNull(clip);
   ((View)clip.getParent().getParent().getParent()).performLongClick();
   shot(a.getRoot(),"selected");
   Assert.assertTrue(hasLabel(a.getRoot(),"Add to favorites"));
   byDescription(a.getRoot(),"Add to favorites").performClick();
   Assert.assertTrue(a.getPrefs().getBoolean("fav:"+items.get(5).getUri(),false));
   shot(a.getRoot(),"saved");
   clip=(TextView)find(a.getRoot(),"Clip 5");
   ((View)clip.getParent().getParent().getParent()).performLongClick();
   byDescription(a.getRoot(),"Remove from favorites").performClick();
   Assert.assertFalse(a.getPrefs().getBoolean("fav:"+items.get(5).getUri(),false));
   a.toggleFav(items.get(5));
   Assert.assertTrue(a.getPrefs().getBoolean("fav:"+items.get(5).getUri(),false));
   a.getExports().batch(items.subList(0,2));
   View sheet=a.getDialog().getWindow().getDecorView();
   Assert.assertNotNull(find(sheet,"Copy to folder"));
   Assert.assertNotNull(find(sheet,"Move to folder"));
   Assert.assertNotNull(find(sheet,"Delete permanently"));
  }
 }
 @Test public void verifiedCopyRejectsDamagedData(){
  byte[] example=new byte[524311];new java.util.Random(1L).nextBytes(example);
  ByteArrayOutputStream output=new ByteArrayOutputStream();
  MediaTransfer.INSTANCE.verify(new ByteArrayInputStream(example),output,()->new ByteArrayInputStream(output.toByteArray()),example.length);
  Assert.assertArrayEquals(example,output.toByteArray());
  byte[] changed=example.clone();changed[10]++;
  Assert.assertThrows(IllegalStateException.class,()->MediaTransfer.INSTANCE.verify(new ByteArrayInputStream(example),new ByteArrayOutputStream(),()->new ByteArrayInputStream(changed),example.length));
  Assert.assertThrows(IllegalStateException.class,()->MediaTransfer.INSTANCE.verify(new ByteArrayInputStream(example),new ByteArrayOutputStream(),()->new ByteArrayInputStream(new byte[30]),example.length));
 }
 static Entry tone(boolean audio,String name){
  // The normal three-second fixture can finish during software canvas capture.
  File file=new File(RuntimeEnvironment.getApplication().getCacheDir(),name+".wav");
  int n=16000*300;
  java.nio.ByteBuffer header=java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
  header.put("RIFF".getBytes()).putInt(n+36).put("WAVEfmt ".getBytes()).putInt(16)
    .putShort((short)1).putShort((short)1).putInt(8000).putInt(16000)
    .putShort((short)2).putShort((short)16).put("data".getBytes()).putInt(n);
  try(RandomAccessFile f=new RandomAccessFile(file,"rw")){f.write(header.array());f.setLength(n+44);}
  catch(IOException ex){throw new AssertionError(ex);}
  return new Entry(android.net.Uri.fromFile(file).toString(),name,"Samples","test",audio);
 }
 @Test public void trackSwipesAndMinimize()throws Exception{
  try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctl.get();a.set("speed",6);
   a.playQueue(java.util.Arrays.asList(tone(true,"First.wav"),tone(true,"Second.wav")),0,true);
   Watch w=a.getSession();
   FrameLayout host=field(w,"host");
   shot(a.getRoot(),"music");
   View artwork=field(w,"artPanel");
   Assert.assertTrue("Cover should have rounded corners",artwork.getClipToOutline());
   Assert.assertEquals("Square artwork",artwork.getWidth(),artwork.getHeight());
   Assert.assertTrue("Cover left inset",artwork.getLeft()>0);
   TextView track=field(field(w,"deck"),"musicTitle");
   int[] titleLocation=new int[2], artLocation=new int[2];
   track.getLocationOnScreen(titleLocation);artwork.getLocationOnScreen(artLocation);
   Assert.assertTrue("Title below cover",titleLocation[1]>=artLocation[1]+artwork.getHeight());
   Assert.assertFalse(hasLabel(host,"Speed"));Assert.assertFalse(hasLabel(host,"Hold speed"));
   Assert.assertEquals(1f,w.getEffectiveRate(),.01f);
   swipe(host,610,360,170,370);
   Assert.assertEquals("Second.wav",w.getNow().getName());
   swipe(host,170,360,580,360);
   Assert.assertEquals("First.wav",w.getNow().getName());
   swipe(host,370,230,370,700);
   shot(a.getRoot(),"musicMini");
   Assert.assertFalse(w.getFull());Assert.assertTrue(w.getWantsPlay());
   w.expand();Assert.assertTrue(w.getFull());
  }
 }
 static void transportBelowTimeline(Watch player){
  ControlDeck deck=field(player,"deck");
  View seek=field(deck,"seek");
  java.util.Map<Key,View> buttons=field(deck,"buttons");
  Assert.assertTrue(seek.getHeight()>0);
  for(Key key:new Key[]{Key.PREV,Key.PLAY,Key.NEXT}){
   Assert.assertTrue(key+" must sit below the timeline",buttons.get(key).getTop()>=seek.getBottom());
  }
 }
 @Test public void portraitTransportPlacement()throws Exception{
  try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctl.get();
   a.playQueue(java.util.Collections.singletonList(tone(false,"Portrait.mp4")),0,false);
   a.getSession().onVideoSizeChanged(new androidx.media3.common.VideoSize(1080,1920));
   shot(a.getRoot(),"portrait");
   transportBelowTimeline(a.getSession());
  }
 }
 @Test @Config(qualifiers="w840dp-h390dp-land-xhdpi") public void videoGesturesAndVolume()throws Exception{
  try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctl.get();a.set("speed",5);
   android.media.AudioManager am=a.getSystemService(android.media.AudioManager.class);
   int stream=android.media.AudioManager.STREAM_MUSIC;
   am.setStreamVolume(stream,am.getStreamMaxVolume(stream)/2,0);
   int before=am.getStreamVolume(stream);
   Assert.assertTrue(before>0);
   // Exercise the video UI using the WAV clock. No hardware video decoder is simulated here.
   a.playQueue(java.util.Collections.singletonList(tone(false,"Winter.mp4")),0,false);
   Watch w=a.getSession();
   w.onVideoSizeChanged(new androidx.media3.common.VideoSize(1920,1080));
   Assert.assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,a.getRequestedOrientation());
   shot(a.getRoot(),"landscape");
   transportBelowTimeline(w);
   ControlDeck deckView=field(w,"deck");
   deckView.quickTools();
   View shortcuts=a.getDialog().getWindow().getDecorView();
   shot(shortcuts,"quickTools");
   CheckBox rotation=(CheckBox)find(shortcuts,"Rotate");
   Assert.assertNotNull(rotation);
   Assert.assertTrue(rotation.isChecked());
   rotation.performClick();
   Assert.assertFalse(hasLabel(deckView,"Rotate"));
   Assert.assertEquals("false",a.getPrefs().getString("control.landscape.ROTATE.visible",""));
   rotation.performClick();
   Assert.assertTrue(hasLabel(deckView,"Rotate"));
   a.getDialog().dismiss();
   Shadows.shadowOf(Looper.getMainLooper()).idle();
   Assert.assertNull("Quick tools dismissed",a.getDialog());
   Assert.assertEquals(before,am.getStreamVolume(stream));
   w.command(Key.RATIO);Assert.assertNull(a.getDialog());
   FrameLayout host=field(w,"host");
   touch(host,MotionEvent.ACTION_DOWN,395,285);
   Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(305));
   Assert.assertEquals(2f,w.getEffectiveRate(),.01f);
   touch(host,MotionEvent.ACTION_CANCEL,395,285);
   Assert.assertEquals(1.25f,w.getEffectiveRate(),.01f);
   Assert.assertFalse(w.getWantsPlay());
   swipe(host,1290,250,1290,540);
   Assert.assertTrue(am.getStreamVolume(stream)<before);
   TextView hud=field(w,"speedReadout");Assert.assertNull(hud.getBackground());
   Assert.assertNotEquals(View.VISIBLE,hud.getVisibility());
   Assert.assertEquals(View.VISIBLE,((View)field(w,"volumeBar")).getVisibility());
   Assert.assertNotEquals(View.VISIBLE,((View)field(w,"lightBar")).getVisibility());
   shot(a.getRoot(),"volume");
   View deck=field(w,"deck");Assert.assertEquals(View.INVISIBLE,deck.getVisibility());
   w.onVideoSizeChanged(new androidx.media3.common.VideoSize(720,1280));
   Assert.assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,a.getRequestedOrientation());
   for(int i=0;i<2;i++){
    touch(host,MotionEvent.ACTION_DOWN,810,240);
    touch(host,MotionEvent.ACTION_UP,810,240);
   }
   Assert.assertTrue("Center double-tap resumes",w.getWantsPlay());
   for(int i=0;i<2;i++){
    touch(host,MotionEvent.ACTION_DOWN,810,240);
    touch(host,MotionEvent.ACTION_UP,810,240);
   }
   Assert.assertFalse("Center double-tap pauses",w.getWantsPlay());
   w.toggle();Assert.assertTrue(w.getWantsPlay());
   w.back();Assert.assertFalse(w.getFull());Assert.assertFalse(w.getWantsPlay());
   w.expand();Assert.assertFalse(w.getWantsPlay());
  }
 }
 @Implements(MediaMetadataRetriever.class)
 public static class Retriever extends ShadowMediaMetadataRetriever {
  @Implementation protected byte[] getEmbeddedPicture() throws Exception {return java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(System.getProperty("cover",fixture("Frame.png"))));}
  @Implementation protected Bitmap getScaledFrameAtTime(long us,int opt,int w,int h){return BitmapFactory.decodeFile(fixture("Frame.png"));}
  @Implementation protected Bitmap getFrameAtTime(long us,int opt){return BitmapFactory.decodeFile(fixture("Frame.png"));}
 }
 @Test public void videoThumbnail() throws Exception { art(false); }
 @Test public void musicThumbnail() throws Exception { art(true); }
 void art(boolean music) throws Exception {
  android.content.Context app=RuntimeEnvironment.getApplication();
  FolderRepository repo=new FolderRepository(app,app.getSharedPreferences("zoop",0));
  ImageView view=new ImageView(app);
  try {
   repo.image(view,new Entry("content://unavailable.provider/test","test","","",music,0,0,""));
   for(int i=0;i<100 && view.getDrawable()==null;i++){Thread.sleep(10);Shadows.shadowOf(Looper.getMainLooper()).idle();}
   view.measure(1073742024,1073742024);view.layout(0,0,200,200);
   if(view.getDrawable()==null) {
    ImageView cached=new ImageView(app);
    repo.image(cached,new Entry("content://unavailable.provider/test","test","","",music,0,0,""));
    view=cached;
   }
   Assert.assertNotNull("missing preview",view.getDrawable());
   Assert.assertTrue(view.getDrawable().getIntrinsicWidth()>0);
   Assert.assertTrue(view.getDrawable().getIntrinsicWidth()<=720);
   System.out.println("state=preview "+view.getDrawable().getIntrinsicWidth()+"x"+view.getDrawable().getIntrinsicHeight());
  } finally { repo.close(); }
 }
 static String fixture(String name){return new File(System.getProperty("fixtures"),name).getPath();}
 static View find(View v,String text){
  if(v instanceof TextView && text.contentEquals(((TextView)v).getText()))return v;
  if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v; for(int i=0;i<g.getChildCount();i++){View x=find(g.getChildAt(i),text);if(x!=null)return x;}}
  return null;
 }
 static void shot(View root,String name)throws Exception{
  Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
  if(System.getProperty("screens")==null)return;
  Bitmap b=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
  root.draw(new Canvas(b));
  try(FileOutputStream out=new FileOutputStream(new File(System.getProperty("screens"),name+".png"))){b.compress(Bitmap.CompressFormat.PNG,100,out);}
 }
 @Test @Config(qualifiers="w390dp-h840dp-night-xhdpi") public void systemDark()throws Exception{ mode(true); }
 @Test @Config(qualifiers="w390dp-h840dp-notnight-xhdpi") public void systemLight()throws Exception{ mode(false); }
 void mode(boolean dark)throws Exception{
  try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctl.get();
   a.set("theme",6);
   a.showLibrary();
   Assert.assertEquals(dark?"Frosted AMOLED":"Frosted White",a.getPalette().getName());
   Assert.assertEquals(dark?Color.BLACK:Color.WHITE,a.getPalette().getBg());
   shot(a.getRoot(),dark?"amoled":"white");
   a.themes();
   View choice=find(a.getDialog().getWindow().getDecorView(),dark?"Frosted White":"Frosted AMOLED");
   Assert.assertNotNull(choice);
   ((View)choice.getParent().getParent()).performClick();
   Assert.assertEquals(dark?Color.WHITE:Color.BLACK,a.getPalette().getBg());
  }
 }
 @Test public void dock() throws Exception {
  try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctl.get();
   View root=a.getRoot();
   shot(root,"home");
   Assert.assertNotNull(byDescription(root,"Settings"));
   View footer=field(a,"footer");
   Assert.assertTrue("Dock covers library",footer.getHeight()<root.getHeight()/6);
   Assert.assertTrue("Dock pinned to bottom",footer.getTop()>root.getHeight()*0.7);
   byDescription(root,"Audio").performClick();
   shot(root,"audio");
   Assert.assertNotNull(find(root,"Tracks"));
   Assert.assertNull(find(root,"History"));
   byDescription(root,"Settings").performClick();
   Assert.assertNull(a.getDialog());
   Assert.assertNotNull(find(a.getRoot(),"Gestures and controls"));
   shot(a.getRoot(),"settings");
   ((View)find(a.getRoot(),"Appearance and themes").getParent().getParent()).performClick();
   Assert.assertNotNull(find(a.getRoot(),"Liquid Glass"));
   Assert.assertNotNull(find(a.getRoot(),"Pure White"));
   Assert.assertNotNull(find(a.getRoot(),"Pure Black"));
   shot(a.getRoot(),"appearance");
   ((View)find(a.getRoot(),"Pure Black").getParent().getParent()).performClick();
   Assert.assertFalse(a.getGlass());Assert.assertEquals(Color.BLACK,a.getPalette().getBg());
   Assert.assertNotNull(find(a.getRoot(),"Pure White"));
   ((View)find(a.getRoot(),"Pure White").getParent().getParent()).performClick();
   Assert.assertFalse(a.getGlass());Assert.assertEquals(Color.WHITE,a.getPalette().getBg());
   shot(a.getRoot(),"whiteSettings");
  }
 }
 @Test public void playerAndQueue()throws Exception{
  try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctl.get();
   Entry song=new Entry(android.net.Uri.fromFile(new File(fixture("Tone.wav")).getAbsoluteFile()).toString(),"Tone.wav","Samples","test",true,0,0,"");
   a.playQueue(java.util.Collections.singletonList(song),0,true);
   for(int i=0;i<400 && a.getSession().getPosition()==0;i++){
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10));Thread.sleep(6);
   }
   Assert.assertTrue("WAV time did not advance",a.getSession().getPosition()>0);
   a.getSession().toggle();
   a.set("theme",8);a.getSession().restyle();
   shot(a.getRoot(),"playerWhite");
   a.getSession().command(dev.zoop.player.Key.QUEUE);
   shot(a.getDialog().getWindow().getDecorView(),"queueWhite");
   a.getDialog().dismiss();
   a.set("theme",9);a.getSession().restyle();
   shot(a.getRoot(),"playerBlack");
   a.getSession().command(dev.zoop.player.Key.MORE);
   shot(a.getDialog().getWindow().getDecorView(),"playbackMenu");
   a.getDialog().dismiss();
   a.getSession().back();shot(a.getRoot(),"mini");
   Assert.assertFalse(a.getSession().getFull());
   a.exitPlayer();
  }
 }

 @Test public void settingsNavigationAndThemes()throws Exception{
  try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctl.get();a.set("reduceMotion",true);
   a.settings();
   for(String category:new String[]{"Audio playback","Video playback","Gestures and controls","Subtitles","Library management","Advanced settings","About Riffwren"}){
    ((View)find(a.getRoot(),category).getParent().getParent()).performClick();
    Assert.assertNull(a.getDialog());
    View page=field(a,"settingsHost");
    Assert.assertNotNull(find(page,category));
    byDescription(page,"Back").performClick();
   }
   for(int i=0;i<13;i++){
    a.set("theme",i);a.showLibrary();
    Assert.assertEquals(i,a.getThemeIndex());
    Assert.assertNotNull(find(a.getRoot(),"Gestures and controls"));
    Assert.assertNotNull(byDescription(a.getRoot(),"Library tools"));
    if(i>=11)Assert.assertEquals(255,a.floatingSurface(12,true).getAlpha());
   }
   byDescription(field(a,"settingsHost"),"Back").performClick();
   Assert.assertNull((Object)field(a,"settingsHost"));
  }
 }
 @Test public void protectedMediaStaysHiddenAcrossSources()throws Exception{
  try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
   MainActivity a=ctl.get();
   String uri="content://com.android.externalstorage.documents/tree/primary%3AMovies/document/primary%3AMovies%2FPrivate%2Fclip.mp4";
   Entry document=new Entry(uri,"clip.mp4","Private","content://com.android.externalstorage.documents/tree/primary%3AMovies\nMovies/Private",false);
   Entry device=new Entry("content://media/external_primary/video/media/3","clip.mp4","Private","device:primary\nMovies/Private",false);
   a.getPrefs().edit().putStringSet("privateFilesFolders",java.util.Collections.singleton(document.getParent())).commit();
   CollectionsMenu fresh=new CollectionsMenu(a);
   try {
    Assert.assertFalse(fresh.visible(document));
    Assert.assertFalse(fresh.visible(device));
    Assert.assertTrue(fresh.visible(new Entry("content://media/external_primary/video/media/9","clip.mp4","Other","device:primary\nMovies/Other",false)));
   } finally {fresh.close();}
  }
 }
}
