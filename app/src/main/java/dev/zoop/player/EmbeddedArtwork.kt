@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.zoop.player

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MediaMetadata
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.*
import androidx.media3.extractor.flac.FlacExtractor
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.ogg.OggExtractor
import androidx.media3.extractor.text.SubtitleParser

/** Read embedded artwork without starting playback or depending on the phone's media service. */
internal object EmbeddedArtwork {
    fun read(app:Context,uri:Uri,extension:String,signal:CancellationSignal):ByteArray?{
        if(uri.scheme!="content"&&uri.scheme!="file")return null
        val extractor:Extractor=when(extension){
            "MP3"->Mp3Extractor()
            "M4A","M4B","MP4"->Mp4Extractor(SubtitleParser.Factory.UNSUPPORTED)
            "FLAC"->FlacExtractor()
            "OGG","OPUS","OGA"->OggExtractor()
            else->return null
        }
        val source=LocalMediaSource.factory(app).createDataSource()
        try{
            // Limit reads, including malformed tags. MP4 may ask to skip directly to a trailing moov.
            var remaining=8*1024*1024
            val reader=DataReader{data,offset,length->
                signal.throwIfCanceled()
                if(remaining<=0)throw java.io.EOFException()
                source.read(data,offset,minOf(length,remaining)).also{if(it>0)remaining-=it}
            }
            fun open(position:Long):DefaultExtractorInput{
                signal.throwIfCanceled()
                val length=source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
                return DefaultExtractorInput(reader,position,if(length>=0)position+length else -1L)
            }
            var input=open(0)
            if(!extractor.sniff(input))return null
            input.resetPeekPosition()
            var foundFormat=false
            var picture:ByteArray?=null
            val output=object:TrackOutput by DiscardingTrackOutput(){
                override fun format(format:Format){
                    foundFormat=true
                    format.metadata?.let{
                        val art=MediaMetadata.Builder().populateFromMetadata(it).build().artworkData
                        if(art!=null)picture=art
                    }
                }
            }
            extractor.init(object:ExtractorOutput{
                override fun track(id:Int,type:Int)=output
                override fun endTracks(){}
                override fun seekMap(seekMap:SeekMap){}
            })
            val seek=PositionHolder()
            repeat(64){
                signal.throwIfCanceled()
                val result=extractor.read(input,seek)
                if(foundFormat||result==Extractor.RESULT_END_OF_INPUT)return picture
                if(result==Extractor.RESULT_SEEK){
                    source.close()
                    input=open(seek.position)
                }
            }
            return picture
        }finally{
            extractor.release()
            source.close()
        }
    }
}
