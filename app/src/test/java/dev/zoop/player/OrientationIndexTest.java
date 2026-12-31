package dev.zoop.player;

import android.content.Context;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowMediaStore;
import org.robolectric.shadows.util.DataSource;

import static android.media.MediaMetadataRetriever.*;
import static org.junit.Assert.*;
import static org.robolectric.shadows.ShadowMediaMetadataRetriever.addMetadata;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,shadows=OrientationIndexTest.Volumes.class)
public class OrientationIndexTest {
    @Implements(MediaStore.class)
    public static class Volumes extends ShadowMediaStore {
        @Implementation protected static Set<String> getExternalVolumeNames(Context app){
            return Set.of(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        }
    }

    @Test public void mediaStoreRotationAppliedOnceAndSurvivesReopening(){
        var app=RuntimeEnvironment.getApplication();
        var table=MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        var provider=new android.content.ContentProvider(){
            public boolean onCreate(){return true;}
            public String getType(Uri uri){return "video/mp4";}
            public android.database.Cursor query(Uri u,String[] projection,String s,String[] args,String order){
                assertEquals(table,u);
                assertEquals(MediaStore.MediaColumns.ORIENTATION,projection[8]);
                var cursor=new android.database.MatrixCursor(projection);
                cursor.addRow(new Object[]{1,"Right.mp4","Movies/",42,123,9000,1920,1080,90});
                cursor.addRow(new Object[]{2,"Left.mp4","Movies/",42,123,9000,1080,1920,270});
                cursor.addRow(new Object[]{3,"Flip.mp4","Movies/",42,123,9000,1920,1080,180});
                cursor.addRow(new Object[]{4,"Missing.mp4","Movies/",42,123,9000,null,1080,null});
                return cursor;
            }
            public Uri insert(Uri u,android.content.ContentValues v){throw new UnsupportedOperationException();}
            public int delete(Uri u,String s,String[] args){throw new UnsupportedOperationException();}
            public int update(Uri u,android.content.ContentValues v,String s,String[] args){throw new UnsupportedOperationException();}
        };
        var info=new android.content.pm.ProviderInfo();
        info.authority=MediaStore.AUTHORITY;
        provider.attachInfo(app,info);
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(info.authority,provider);
        var rows=new ArrayList<Entry>();
        var signal=new CancellationSignal();
        try(var index=new LibraryIndex(app)){
            index.device(0,signal,(key,row)->{rows.add(row);return kotlin.Unit.INSTANCE;});
            assertEquals(4,rows.size());
            assertEquals(9f/16f,rows.get(0).getDisplayRatio(),0f);
            assertEquals(16f/9f,rows.get(1).getDisplayRatio(),0f);
            assertEquals(16f/9f,rows.get(2).getDisplayRatio(),0f);
            assertEquals(0f,rows.get(3).getDisplayRatio(),0f);
            assertSame("Known durations should not open the file for a ratio",rows.get(3),index.read(rows.get(3)));
            index.saveListing(6,Map.of(),rows,signal);
        }
        try(var index=new LibraryIndex(app)){
            var listing=index.listing(6);
            for(var row:rows)assertEquals(row,listing.get(row.getUri()));
        }
    }

    @Test public void existingMetadataPassCachesRotationOnlyForTheSameFile(){
        var app=RuntimeEnvironment.getApplication();
        var clip=new Entry("content://samples/42","Clip.mp4","Clips","test",false,40,123);
        var source=DataSource.toDataSource(app,Uri.parse(clip.getUri()));
        addMetadata(source,METADATA_KEY_DURATION,"9000");
        addMetadata(source,METADATA_KEY_VIDEO_WIDTH,"1920");
        addMetadata(source,METADATA_KEY_VIDEO_HEIGHT,"1080");
        addMetadata(source,METADATA_KEY_VIDEO_ROTATION,"270");
        var signal=new CancellationSignal();
        try(var index=new LibraryIndex(app)){
            index.saveListing(6,Map.of(),List.of(clip),signal);
            var details=index.read(clip);
            assertEquals(9f/16f,details.getDisplayRatio(),0f);
            assertEquals(1080,details.getPixels());
            assertEquals(9000L,details.getLengthMs());
            var listing=index.listing(6);
            assertEquals(details,listing.get(clip.getUri()));
            var changed=new Entry(clip.getUri(),clip.getName(),"Clips","test",false,40,124);
            index.saveListing(6,listing,List.of(changed),signal);
            assertEquals(changed,index.listing(6).get(clip.getUri()));
        }
    }

    @Test public void versionThreeKeepsListingsAndMetadataWithoutGuessingOrientation(){
        var app=RuntimeEnvironment.getApplication();
        try(var db=app.openOrCreateDatabase("details.db",Context.MODE_PRIVATE,null)){
            db.execSQL("CREATE TABLE inventory(settings INTEGER)");
            db.execSQL("INSERT INTO inventory VALUES(6)");
            db.execSQL("CREATE TABLE library(uri TEXT PRIMARY KEY,name TEXT,folder TEXT,parent TEXT,audio INTEGER,"+
                "modified INTEGER,bytes INTEGER,source TEXT,duration INTEGER,pixels INTEGER,discovered INTEGER,artist TEXT)");
            db.execSQL("CREATE TABLE details(uri TEXT PRIMARY KEY,modified INTEGER,size INTEGER,duration INTEGER,pixels INTEGER,artist TEXT)");
            db.execSQL("INSERT INTO library VALUES('u','Clip.mp4','Clips','test',0,40,123,'source',0,0,77,NULL)");
            db.execSQL("INSERT INTO details VALUES('u',40,123,9000,1080,NULL)");
            db.setVersion(3);
        }
        try(var index=new LibraryIndex(app)){
            assertEquals(new Entry("u","Clip.mp4","Clips","test",false,40,123,"source",9000,1080,77),
                index.listing(6).get("u"));
        }
    }
}
