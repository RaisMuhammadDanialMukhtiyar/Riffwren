package dev.zoop.player;

import android.content.*;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;
import android.view.WindowManager;
import java.io.*;
import java.nio.file.Files;
import java.util.List;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static dev.zoop.player.PlayerUiTest.*;
import static dev.zoop.player.MusicTest.advance;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w360dp-h812dp-xhdpi",shadows=PlayerUiTest.Retriever.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PrivateMediaTest {
    private Context app;
    private PrivateStore store;
    private File source;
    private Entry entry;
    private byte[] media;
    @Before public void prepare() throws Exception {
        app=RuntimeEnvironment.getApplication();
        store=new PrivateStore(app);
        media=Files.readAllBytes(new File(fixture("Tone.wav")).toPath());
        source=new File(app.getCacheDir(),"sample.wav");
        Files.write(source.toPath(),media);
        entry=new Entry("content://media/external_primary/audio/media/42","sample.wav",
            "Samples","device:primary\nSamples",true,1,source.length(),"MediaStore");
        ContentProvider provider=new ContentProvider(){
            public boolean onCreate(){return true;}
            public String getType(Uri uri){return "audio/wav";}
            public Cursor query(Uri u,String[] p,String s,String[] args,String order){return null;}
            public Uri insert(Uri u,ContentValues v){throw new AssertionError();}
            public int delete(Uri u,String s,String[] args){throw new AssertionError("Must use Android consent");}
            public int update(Uri u,ContentValues v,String s,String[] args){throw new AssertionError();}
            public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
                return ParcelFileDescriptor.open(source,ParcelFileDescriptor.MODE_READ_ONLY);
            }
        };
        var info=new ProviderInfo();info.authority="media";provider.attachInfo(app,info);
        ShadowContentResolver.registerProviderInternal(info.authority,provider);
    }
    private File file(PrivateStore.Item item){return new File(Uri.parse(item.getFile().getUri()).getPath());}
    @Test public void verifiedCopySurvivesRestartAndDeclinedDeletion() throws Exception {
        var transfer=store.move(List.of(entry,entry));
        assertEquals(1,transfer.getApprovals().size());
        assertEquals(0,transfer.getRemoved().size());
        assertTrue(source.isFile());
        PrivateStore reopened=new PrivateStore(app);
        var item=reopened.list().get(0);
        assertTrue(item.getPending());
        assertTrue(file(item).getCanonicalPath().startsWith(app.getNoBackupFilesDir().getCanonicalPath()+File.separator));
        assertArrayEquals(media,Files.readAllBytes(file(item).toPath()));
        assertEquals(1,reopened.move(List.of(entry)).getApprovals().size());
        assertEquals(1,reopened.list().size());
        media[100]^=1;
        Files.write(source.toPath(),media);
        var retry=reopened.move(List.of(entry));
        assertEquals(0,retry.getApprovals().size());
        assertEquals(1,retry.getIncomplete());
        assertArrayEquals(media,Files.readAllBytes(source.toPath()));
        assertTrue(reopened.remove(item));
        assertTrue(source.isFile());
        assertTrue(reopened.list().isEmpty());
    }
    @Test public void shortReadNeverRequestsDeletion()throws Exception{
        Files.write(source.toPath(),new byte[40]);
        var transfer=store.move(List.of(entry));
        assertEquals(1,transfer.getFailed());
        assertTrue(transfer.getApprovals().isEmpty());
        assertTrue(store.list().isEmpty());assertTrue(source.isFile());
    }
    private Uri installFolder(File directory){
        String authority="riffwren.test.shared";
        var provider=new DocumentsProvider(){
            public boolean onCreate(){return true;}
            public boolean isChildDocument(String parent,String id){return parent.equals("shared");}
            public Cursor queryRoots(String[] p){return new MatrixCursor(p);}
            private void add(MatrixCursor rows,File f){
                var row=rows.newRow();
                for(String col:rows.getColumnNames())row.add(switch(col){
                    case "_display_name","document_id" -> f.getName();
                    case "_size" -> f.length();
                    case "mime_type" -> "audio/wav";
                    default -> null;
                });
            }
            public Cursor queryDocument(String id,String[] p){
                var rows=new MatrixCursor(p==null?new String[]{"document_id","_display_name","mime_type","_size"}:p);
                File f=new File(directory,id);if(f.isFile())add(rows,f);return rows;
            }
            public Cursor queryChildDocuments(String id,String[] p,String order){
                var rows=new MatrixCursor(p);for(File f:directory.listFiles())add(rows,f);
                return rows;
            }
            public String createDocument(String parent,String mime,String name){
                assertFalse(new File(directory,name).exists());
                return name;
            }
            public void deleteDocument(String id){
                assertTrue(new File(directory,id).delete());
            }
            public ParcelFileDescriptor openDocument(String id,String mode,android.os.CancellationSignal signal)throws FileNotFoundException{
                return ParcelFileDescriptor.open(new File(directory,id),ParcelFileDescriptor.parseMode(mode));
            }
        };
        var info=new ProviderInfo();
        info.authority=authority;info.packageName=app.getPackageName();
        info.exported=true;info.grantUriPermissions=true;
        info.readPermission=info.writePermission="android.permission.MANAGE_DOCUMENTS";
        provider.attachInfo(app,info);
        ShadowContentResolver.registerProviderInternal(info.authority,provider);
        var resolve=new android.content.pm.ResolveInfo();resolve.providerInfo=info;
        Shadows.shadowOf(app.getPackageManager()).addResolveInfoForIntent(new Intent(DocumentsContract.PROVIDER_INTERFACE),resolve);
        return DocumentsContract.buildTreeDocumentUri(authority,"shared");
    }
    @Test public void folderMoveAndRestoreNeverOverwriteAnExistingFile()throws Exception{
        File shared=new File(app.getCacheDir(),"public-samples");
        assertTrue(shared.mkdir());
        Uri tree=installFolder(shared);
        File sharedFile=new File(shared,"Original.wav");
        Files.write(sharedFile.toPath(),media);
        Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,sharedFile.getName());
        Entry doc=new Entry(uri.toString(),sharedFile.getName(),"Samples","shared",true,1,sharedFile.length(),tree.toString());
        var transfer=store.move(List.of(doc));
        assertEquals("Provider move",1,transfer.getRemoved().size());
        assertFalse(sharedFile.exists());
        var items=store.list();
        assertEquals(1,items.size());assertFalse(items.get(0).getPending());
        Files.write(sharedFile.toPath(),new byte[]{1,2,3});
        assertTrue(store.restore(items,tree).isEmpty());
        assertEquals(1,store.list().size());
        assertArrayEquals(new byte[]{1,2,3},Files.readAllBytes(sharedFile.toPath()));
        assertTrue(sharedFile.delete());
        assertEquals("Verified restore",1,store.restore(items,tree).size());
        assertArrayEquals(media,Files.readAllBytes(sharedFile.toPath()));
        assertTrue(store.list().isEmpty());
    }
    @Test public void approvedMovePlaysPrivatelyAndExitsOnBack()throws Exception{
        var transfer=store.move(List.of(entry));
        assertEquals(1,transfer.getApprovals().size());
        // Simulate the system removing only our disposable test fixture after consent.
        assertTrue(source.delete());
        assertEquals(1,store.approved(transfer.getApprovals()).size());
        var item=new PrivateStore(app).list().get(0);
        assertFalse(item.getPending());
        assertArrayEquals(media,Files.readAllBytes(file(item).toPath()));
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();
            a.set("reduceMotion",true);
            a.getPrefs().edit().putLong("seen:"+entry.getUri(),20).putString("lastTitle:"+entry.getUri(),entry.getName()).apply();
            a.onPrivateMoved(List.of(entry));
            assertFalse(a.getPrefs().contains("lastTitle:"+entry.getUri()));
            Entry locked=item.getFile();
            assertFalse(a.getCollections().visible(locked));
            assertTrue(a.getCollections().privateEntry(locked));
            a.playQueue(List.of(locked),0,false);advance(350);
            assertFalse(a.getSession().getCanBackground());
            assertTrue((a.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0);
            a.startedPlaying(locked);a.saveTime(locked,7000,30000);
            assertFalse(a.getPrefs().contains("seen:"+locked.getUri()));
            assertFalse(a.getPrefs().contains("resume:"+locked.getUri()));
            a.getSession().back();advance(100);
            assertNull(a.getSession());
            assertEquals(0,a.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE);
        }
    }
    @Test public void warnsBeforeMoveAndInsidePrivate()throws Exception{
        try(var ctl=Robolectric.buildActivity(MainActivity.class).setup()){
            MainActivity a=ctl.get();a.set("reduceMotion",true);
            var menu=a.getCollections();
            String warning="Uninstalling Riffwren or clearing app data permanently deletes these files. Restore them first.";
            ReflectionHelpers.callInstanceMethod(menu,"confirmMove",ReflectionHelpers.ClassParameter.from(List.class,List.of(entry)));
            assertNotNull(find(a.getDialog().getWindow().getDecorView(),warning));
            assertTrue((a.getDialog().getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0);
            shot(a.getDialog().getWindow().getDecorView(),"017-private-move");
            a.getDialog().dismiss();
            assertTrue(store.list().isEmpty());assertTrue(source.isFile());
            store.move(List.of(entry));
            ReflectionHelpers.callInstanceMethod(menu,"privatePage",ReflectionHelpers.ClassParameter.from(List.class,store.list()),
                ReflectionHelpers.ClassParameter.from(int.class,0));
            assertNotNull(find(a.getDialog().getWindow().getDecorView(),warning));
            assertNotNull(find(a.getDialog().getWindow().getDecorView(),"Copy only · Original removal unconfirmed"));
            shot(a.getDialog().getWindow().getDecorView(),"017-private");
            menu.onStop();advance(30);
            assertTrue(a.getDialog()==null||!a.getDialog().isShowing());
        }
    }
}
