/* LibVLC 3 public API. Decode into a bounded memory buffer, without a window,
 * playback session, hardware video decoder or audio output. */
typedef __SIZE_TYPE__ Size;
typedef __PTRDIFF_TYPE__ Count;
typedef unsigned long long U64;
typedef unsigned int Pixel;
extern void *calloc(Size,Size);
extern void free(void *);
extern void *libvlc_new(int,const char *const *);
extern void libvlc_release(void *);
extern void libvlc_media_add_option(void *,const char *);
extern void libvlc_media_release(void *);
extern void *libvlc_media_player_new_from_media(void *);
extern void libvlc_media_player_release(void *);
extern int libvlc_media_player_play(void *);
extern int libvlc_media_player_get_state(void *);
extern void libvlc_media_player_stop(void *);
extern void libvlc_video_set_callbacks(void *,void *(*)(void *,void **),
    void (*)(void *,void *,void *const *),void (*)(void *,void *),void *);
extern void libvlc_video_set_format_callbacks(void *,unsigned (*)(void **,char *,unsigned *,unsigned *,unsigned *,unsigned *),void (*)(void *));
extern void *libvlc_media_new_callbacks(void *,int (*)(void *,void **,U64 *),
    Count (*)(void *,unsigned char *,Size),int (*)(void *,U64),void (*)(void *),void *);

enum { EDGE=384 };
typedef struct {
    void *player;
    int fd;
    U64 offset, length, cursor;
    unsigned width, height, stride;
    _Atomic int ready;
    Pixel *buffer;
    Pixel frame[EDGE*EDGE];
    unsigned char storage[EDGE*EDGE*4+31];
} Preview;

#ifdef _WIN32
int _fltused=0;
#define API __declspec(dllexport)
extern long long _lseeki64(int,long long,int);
extern int _read(int,void *,unsigned);
#else
#define API static
extern Count pread64(int,void *,Size,long long);
#endif
static int open_file(void *opaque,void **out,U64 *length) {
    Preview *p=opaque;
    *out=p; *length=p->length; p->cursor=0;
    return 0;
}
static Count read_file(void *opaque,unsigned char *buf,Size count) {
    Preview *p=opaque;
    if (count>p->length-p->cursor) count=(Size)(p->length-p->cursor);
    if (!count) return 0;
#ifdef _WIN32
    if (_lseeki64(p->fd,p->offset+p->cursor,0)<0) return -1;
    Count n=_read(p->fd,buf,(unsigned)count);
#else
    Count n=pread64(p->fd,buf,count,(long long)(p->offset+p->cursor));
#endif
    if (n>0) p->cursor+=n;
    return n;
}
static int seek_file(void *opaque,U64 position) {
    Preview *p=opaque;
    if (position>p->length) return -1;
    p->cursor=position;
    return 0;
}
static unsigned setup(void **opaque,char *chroma,unsigned *w,unsigned *h,unsigned *pitch,unsigned *lines) {
    Preview *p=*opaque;
    unsigned longest=*w>*h?*w:*h;
    if (!*w || !*h || longest>65536) return 0;
    if (longest>EDGE) { float scale=(float)EDGE/(float)longest; *w=(unsigned)(*w*scale+0.5f); *h=(unsigned)(*h*scale+0.5f); }
    if (!*w || !*h) return 0;
    chroma[0]='R'; chroma[1]='V'; chroma[2]='3'; chroma[3]='2';
    p->width=*w; p->height=*h;
    p->stride=(*w+7u)&~7u;
    *pitch=p->stride*4; *lines=(*h+31u)&~31u;
    return 1;
}
static void *lock(void *opaque,void **planes) {
    Preview *p=opaque;
    *planes=p->buffer;
    return p;
}
static void unlock(void *opaque,void *id,void *const *planes) {
    Preview *p=opaque;
    if (p->ready) return;
    // RV32 on little-endian ABIs is B,G,R,X. Publish only a complete frame.
    for (unsigned y=0;y<p->height;y++)
        for (unsigned x=0;x<p->width;x++)
            p->frame[y*p->width+x]=p->buffer[y*p->stride+x]|0xff000000u;
    p->ready=(int)(p->width<<16 | p->height);
}
API void *preview_create(void) {
    const char *args[]={"--no-audio","--no-spu","--no-osd","--no-video-title-show",
        "--no-sub-autodetect-file","--avcodec-threads=2","--no-drop-late-frames","--quiet"};
    return libvlc_new(sizeof(args)/sizeof(*args),args);
}
API void preview_destroy(void *lib) { libvlc_release(lib); }
API void preview_stop(Preview *p) {
    if (p->player) {
        libvlc_media_player_stop(p->player);
        libvlc_media_player_release(p->player);
    }
    free(p);
}
API Preview *preview_start(void *lib,int fd,U64 offset,U64 length,const char *start) {
    if (!lib || fd<0 || !length || offset>0x7fffffffffffffffULL || length>0x7fffffffffffffffULL-offset) return 0;
    Preview *p=calloc(1,sizeof(*p));
    if (!p) return 0;
    p->buffer=(Pixel *)(((Size)p->storage+31)&~(Size)31);
    p->fd=fd; p->offset=offset; p->length=length;
    void *m=libvlc_media_new_callbacks(lib,open_file,read_file,seek_file,0,p);
    if (!m) { free(p); return 0; }
    libvlc_media_add_option(m,":codec=dav1d,avcodec,all");
    libvlc_media_add_option(m,":avcodec-hw=none");
    libvlc_media_add_option(m,":file-caching=80");
    if (*start) libvlc_media_add_option(m,start);
    p->player=libvlc_media_player_new_from_media(m);
    libvlc_media_release(m);
    if (!p->player) { free(p); return 0; }
    libvlc_video_set_callbacks(p->player,lock,unlock,0,p);
    libvlc_video_set_format_callbacks(p->player,setup,0);
    if (libvlc_media_player_play(p->player)) { preview_stop(p); return 0; }
    return p;
}
API int preview_state(Preview *p) {
    int ended=libvlc_media_player_get_state(p->player)>=6;
    int size=p->ready;
    return size?size:(ended?-1:0);
}
#ifdef _WIN32
API Pixel *preview_pixels(Preview *p) { return p->frame; }
#else
#include <jni.h>
#define JNI(name) JNIEXPORT JNICALL Java_dev_zoop_player_SoftwarePreview_##name
jlong JNI(create)(JNIEnv *e,jobject self) { return (jlong)(Size)preview_create(); }
void JNI(destroy)(JNIEnv *e,jobject self,jlong lib) { preview_destroy((void *)(Size)lib); }
jlong JNI(start)(JNIEnv *e,jobject self,jlong lib,jint fd,jlong off,jlong len,jstring option) {
    const char *str=(*e)->GetStringUTFChars(e,option,0);
    if (!str) return 0;
    Preview *p=preview_start((void *)(Size)lib,fd,off,len,str);
    (*e)->ReleaseStringUTFChars(e,option,str);
    return (jlong)(Size)p;
}
jint JNI(state)(JNIEnv *e,jobject self,jlong id) { return preview_state((Preview *)(Size)id); }
void JNI(copy)(JNIEnv *e,jobject self,jlong id,jintArray out) {
    Preview *p=(Preview *)(Size)id;
    unsigned size=p->ready, n=(size>>16)*(size&65535);
    if (n && n<=EDGE*EDGE && (*e)->GetArrayLength(e,out)==(int)n)
        (*e)->SetIntArrayRegion(e,out,0,n,(const jint *)p->frame);
}
void JNI(stop)(JNIEnv *e,jobject self,jlong id) { preview_stop((Preview *)(Size)id); }
#endif
