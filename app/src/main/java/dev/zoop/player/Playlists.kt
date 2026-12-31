package dev.zoop.player

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal data class Playlist(val id:Long, val name:String, val items:List<String>)

/** Used on CollectionsMenu's single I/O worker. A playlist is an ordered set of library URIs. */
internal class Playlists(context:Context):SQLiteOpenHelper(context,"playlists.db",null,1){
    override fun onConfigure(db:SQLiteDatabase){db.setForeignKeyConstraintsEnabled(true)}
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE playlist(id INTEGER PRIMARY KEY, name TEXT NOT NULL COLLATE NOCASE UNIQUE)")
        db.execSQL("""CREATE TABLE item(
            owner INTEGER NOT NULL REFERENCES playlist(id) ON DELETE CASCADE,
            uri TEXT NOT NULL, position INTEGER NOT NULL, PRIMARY KEY(owner,uri))""")
        db.execSQL("CREATE INDEX playback_order ON item(owner,position)")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int)=error("Unknown playlist version")

    private fun transaction(op:SQLiteDatabase.()->Unit){
        val db=writableDatabase
        db.beginTransaction()
        try{db.op();db.setTransactionSuccessful()}finally{db.endTransaction()}
    }
    fun all():List<Playlist>{
        val rows=mutableListOf<Playlist>()
        readableDatabase.rawQuery("""SELECT p.id,p.name,i.uri FROM playlist p
            LEFT JOIN item i ON i.owner=p.id ORDER BY p.name,i.position""",null).use{c->
            var items=mutableListOf<String>()
            while(c.moveToNext()){
                val id=c.getLong(0)
                if(rows.lastOrNull()?.id!=id){
                    items=mutableListOf()
                    rows.add(Playlist(id,c.getString(1),items))
                }
                if(!c.isNull(2))items.add(c.getString(2))
            }
        }
        return rows
    }
    private fun SQLiteDatabase.append(id:Long,items:List<String>){
        compileStatement("INSERT OR IGNORE INTO item(owner,uri,position) VALUES(?,?,?)").use{stmt->
            var pos=rawQuery("SELECT coalesce(max(position),-1) FROM item WHERE owner=?",arrayOf(id.toString()))
                .use{it.moveToFirst();it.getLong(0)}
            stmt.bindLong(1,id)
            for(uri in items){
                stmt.bindString(2,uri);stmt.bindLong(3,++pos);stmt.executeInsert()
            }
        }
    }
    fun add(name:String,items:List<String>,create:Boolean)=transaction{
        if(create)execSQL("INSERT INTO playlist(name) VALUES(?)",arrayOf(name))
        val id=rawQuery("SELECT id FROM playlist WHERE name=?",arrayOf(name)).use{check(it.moveToFirst());it.getLong(0)}
        append(id,items)
    }
    fun merge(lists:Map<String,List<String>>)=transaction{
        for((name,items) in lists){
            execSQL("INSERT OR IGNORE INTO playlist(name) VALUES(?)",arrayOf(name))
            val id=rawQuery("SELECT id FROM playlist WHERE name=?",arrayOf(name)).use{check(it.moveToFirst());it.getLong(0)}
            append(id,items)
        }
    }
    fun replace(id:Long,items:List<String>)=transaction{
        delete("item","owner=?",arrayOf(id.toString()))
        append(id,items)
    }
    fun rename(id:Long,name:String)=writableDatabase.execSQL("UPDATE playlist SET name=? WHERE id=?",arrayOf<Any>(name,id))
    fun delete(id:Long)=writableDatabase.delete("playlist","id=?",arrayOf(id.toString()))
    fun changed(old:String,new:String?)=transaction{
        if(new!=null)execSQL("UPDATE OR IGNORE item SET uri=? WHERE uri=?",arrayOf(new,old))
        delete("item","uri=?",arrayOf(old))
    }
}
