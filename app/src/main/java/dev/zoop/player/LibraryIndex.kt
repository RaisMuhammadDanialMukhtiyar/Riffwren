package dev.zoop.player

import android.content.*
import android.database.sqlite.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.CancellationSignal
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as M

// A saved listing is shown only for sources that still have read access.
class LibraryIndex(private val app:Context):SQLiteOpenHelper(app,"details.db",null,4) {
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE details(uri TEXT PRIMARY KEY,modified INTEGER,size INTEGER,
            duration INTEGER,pixels INTEGER,artist TEXT,display_ratio REAL NOT NULL DEFAULT 0)""")
        createListing(db)
    }
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int){
        if(old<2)createListing(db)
        else if(old<3)db.execSQL("ALTER TABLE library ADD COLUMN artist TEXT")
        if(old<3)db.execSQL("ALTER TABLE details ADD COLUMN artist TEXT")
        if(old<4&&new>=4){
            // A version 1 database just received the current listing schema above.
            if(old>=2)db.execSQL("ALTER TABLE library ADD COLUMN display_ratio REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE details ADD COLUMN display_ratio REAL NOT NULL DEFAULT 0")
        }
    }
    private fun createListing(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE library(uri TEXT PRIMARY KEY, name TEXT, folder TEXT, parent TEXT,
            audio INTEGER, modified INTEGER, bytes INTEGER, source TEXT, duration INTEGER, pixels INTEGER, discovered INTEGER,
            artist TEXT, display_ratio REAL NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE TABLE inventory(settings INTEGER)")
    }
    fun forget(items:List<Entry>){
        val db=writableDatabase
        db.beginTransaction()
        try{
            for(e in items){
                db.delete("library","uri=?",arrayOf(e.uri))
                db.delete("details","uri=?",arrayOf(e.uri))
            }
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    fun listing(settings:Int):Map<String,Entry>{
        val db=readableDatabase
        db.rawQuery("SELECT settings FROM inventory LIMIT 1",null).use{
            if(!it.moveToFirst()||it.getInt(0)!=settings)return emptyMap()
        }
        val result=linkedMapOf<String,Entry>()
        // One indexed join instead of a separate metadata query for each file.
        db.rawQuery("""SELECT l.uri,l.name,l.folder,l.parent,l.audio,l.modified,l.bytes,l.source,
            COALESCE(NULLIF(d.duration,0),l.duration),COALESCE(NULLIF(d.pixels,0),l.pixels),
            l.discovered,COALESCE(l.artist,d.artist),COALESCE(NULLIF(l.display_ratio,0),d.display_ratio,0)
            FROM library l LEFT JOIN details d ON d.uri=l.uri AND d.modified=l.modified AND d.size=l.bytes""",null).use{c->
            while(c.moveToNext()){
                val uri=c.getString(0)
                result[uri]=Entry(uri,c.getString(1),c.getString(2),c.getString(3),c.getInt(4)!=0,
                    c.getLong(5),c.getLong(6),c.getString(7),c.getLong(8),c.getInt(9),c.getLong(10),c.getString(11),c.getFloat(12))
            }
        }
        return result
    }
    fun saveListing(settings:Int,previous:Map<String,Entry>,rows:List<Entry>,signal:CancellationSignal){
        val changed=rows.filter{previous[it.uri]!=it}
        if(previous.isNotEmpty()&&previous.size==rows.size&&changed.isEmpty())return
        val db=writableDatabase
        db.beginTransaction()
        try{
            if(previous.isEmpty())db.execSQL("DELETE FROM library")
            else{
                val current=rows.mapTo(hashSetOf()){it.uri}
                for(uri in previous.keys)if(uri !in current)db.delete("library","uri=?",arrayOf(uri))
            }
            db.compileStatement("INSERT OR REPLACE INTO library VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)").use{q->
                for(e in changed){
                    signal.throwIfCanceled()
                    q.bindString(1,e.uri);q.bindString(2,e.name);q.bindString(3,e.folder);q.bindString(4,e.parent)
                    q.bindLong(5,if(e.audio)1L else 0L);q.bindLong(6,e.modified);q.bindLong(7,e.bytes);q.bindString(8,e.source)
                    q.bindLong(9,e.lengthMs);q.bindLong(10,e.pixels.toLong());q.bindLong(11,e.discoveredAt)
                    if(e.artist==null)q.bindNull(12) else q.bindString(12,e.artist)
                    q.bindDouble(13,e.displayRatio.toDouble())
                    q.executeInsert()
                }
            }
            db.execSQL("DELETE FROM inventory")
            db.execSQL("INSERT INTO inventory VALUES (?)",arrayOf<Any>(settings))
            signal.throwIfCanceled()
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    fun device(role:Int,signal:CancellationSignal,accept:(String,Entry)->Unit){
        val audio=role==1
        for(volume in MediaStore.getExternalVolumeNames(app)){
            val table=if(audio)MediaStore.Audio.Media.getContentUri(volume) else MediaStore.Video.Media.getContentUri(volume)
            val columns=arrayOf(M._ID,M.DISPLAY_NAME,M.RELATIVE_PATH,M.DATE_MODIFIED,M.SIZE,M.DURATION,M.WIDTH,M.HEIGHT)
            val projection=if(audio)columns+arrayOf(MediaStore.Audio.Media.ARTIST,MediaStore.Audio.Media.ALBUM_ARTIST)
                else columns+M.ORIENTATION
            app.contentResolver.query(table,projection,null,null,null,signal)?.use{c->
                while(c.moveToNext()){
                    signal.throwIfCanceled()
                    val path=c.getString(2).orEmpty().trimEnd('/')
                    val name=c.getString(1)?:continue
                    val uri=ContentUris.withAppendedId(table,c.getLong(0)).toString()
                    val id=if(volume==MediaStore.VOLUME_EXTERNAL_PRIMARY)"primary" else volume.lowercase()
                    val width=c.getInt(6)
                    val height=c.getInt(7)
                    accept(id+":"+listOf(path,name).filter{it.isNotEmpty()}.joinToString("/"),
                        Entry(uri,name,path.substringAfterLast('/').ifBlank{"Device"},"device:"+volume+"\n"+path,
                        audio,c.getLong(3)*1000,c.getLong(4),"MediaStore",c.getLong(5),minOf(width,height),
                        artist=if(audio)LibraryRules.artistTag(c.getString(8),c.getString(9)) else null,
                        displayRatio=if(audio)0f else LibraryRules.displayRatio(width,height,c.getInt(8))))
                }
            }
        }
    }
    fun read(e:Entry):Entry {
        if(e.lengthMs>0&&(!e.audio||e.artist!=null))return e
        val data=MediaMetadataRetriever().use{m->
            m.setDataSource(app,Uri.parse(e.uri))
            fun number(key:Int)=m.extractMetadata(key)?.toIntOrNull()?:0
            val artist=if(e.audio)LibraryRules.artistTag(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)).ifBlank{e.artist.orEmpty()} else null
            val width=number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val height=number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            e.copy(lengthMs=e.lengthMs.takeIf{it>0}?:number(MediaMetadataRetriever.METADATA_KEY_DURATION).toLong(),
                pixels=minOf(width,height).takeIf{it>0}?:e.pixels,artist=artist,
                displayRatio=if(e.audio||e.displayRatio>0f)e.displayRatio else
                    LibraryRules.displayRatio(width,height,number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)))
        }
        if(data.lengthMs>0||data.artist!=null||data.displayRatio>0f)
            writableDatabase.execSQL("INSERT OR REPLACE INTO details VALUES(?,?,?,?,?,?,?)",
                arrayOf<Any?>(e.uri,e.modified,e.bytes,data.lengthMs,data.pixels,data.artist,data.displayRatio))
        return data
    }
}
