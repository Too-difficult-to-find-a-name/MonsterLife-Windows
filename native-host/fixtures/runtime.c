/* Authored ARM/Bionic integration fixture. No original game code or headers. */
typedef unsigned int size_t;
typedef int ssize_t;
typedef unsigned long pthread_t;
typedef struct { volatile int value; } pthread_mutex_t;
extern void *malloc(size_t);
extern void *calloc(size_t,size_t);
extern void *realloc(void *,size_t);
extern void free(void *);
extern void *memset(void *,int,size_t);
extern void *memcpy(void *,const void *,size_t);
extern int memcmp(const void *,const void *,size_t);
extern int open(const char *,int,...);
extern ssize_t read(int,void *,size_t);
extern ssize_t write(int,const void *,size_t);
extern int lseek(int,int,int);
extern int close(int);
extern int chdir(const char *);
extern char *getcwd(char *,size_t);
extern int *__errno(void);
extern double sin(double);
extern double sqrt(double);
extern double pow(double,double);
extern int pthread_create(pthread_t *,const void *,void *(*)(void *),void *);
extern int pthread_join(pthread_t,void **);
extern int pthread_mutex_init(pthread_mutex_t *,const void *);
extern int pthread_mutex_lock(pthread_mutex_t *);
extern int pthread_mutex_unlock(pthread_mutex_t *);
extern int pthread_mutex_destroy(pthread_mutex_t *);

/* Exercise an imported function-pointer relocation as well as PLT calls. */
void *(*volatile runtime_allocator)(size_t)=malloc;

unsigned runtime_memory(unsigned length,unsigned seed) {
    if(length==0||length>16384)return 0xdead0001;
    unsigned char *a=runtime_allocator(length),*b=malloc(length);
    if(!a||!b)return 0xdead0002;
    memset(a,0xa5,length);memset(b,0,length);
    for(unsigned i=0;i<length;i++)a[i]=(unsigned char)(seed+i*17);
    memcpy(b,a,length);
    if(memcmp(a,b,length)!=0)return 0xdead0003;
    unsigned checksum=5381;
    for(unsigned i=0;i<length;i++)checksum=(checksum*33)^b[i];
    free(a);free(b);return checksum;
}

int runtime_calloc_realloc(void) {
    unsigned char *p=calloc(17,8);
    if(!p)return 1;
    for(unsigned i=0;i<136;i++)if(p[i]!=0)return 2;
    for(unsigned i=0;i<136;i++)p[i]=(unsigned char)(i+1);
    unsigned char *q=realloc(p,8192);
    if(!q){free(p);return 3;}
    for(unsigned i=0;i<136;i++)if(q[i]!=(unsigned char)(i+1))return 4;
    memset(q+136,0x5a,8192-136);free(q);return 0;
}

int runtime_file(const char *path) {
    const unsigned char payload[]={77,76,32,66,105,111,110,105,99,0,255,17,42};
    unsigned char buffer[sizeof(payload)];
    int fd=open(path,0x242,0600); /* O_RDWR|O_CREAT|O_TRUNC */
    if(fd<0)return -100-*__errno();
    if(write(fd,payload,sizeof(payload))!=(ssize_t)sizeof(payload)){close(fd);return -2;}
    if(lseek(fd,0,0)!=0){close(fd);return -3;}
    if(read(fd,buffer,sizeof(buffer))!=(ssize_t)sizeof(buffer)){close(fd);return -4;}
    if(memcmp(buffer,payload,sizeof(payload))!=0){close(fd);return -5;}
    if(close(fd)!=0)return -6;
    return sizeof(payload);
}

int runtime_missing_file(const char *path) {
    int fd=open(path,0);
    if(fd>=0){close(fd);return -1;}
    return *__errno();
}

int runtime_cwd(const char *directory,char *output,unsigned capacity) {
    if(chdir(directory)!=0)return -100-*__errno();
    if(getcwd(output,capacity)!=output)return -200-*__errno();
    return runtime_file("cwd-relative.bin");
}

int runtime_cwd_errors(void) {
    char too_small[1];
    if(getcwd(too_small,sizeof(too_small))!=0||*__errno()!=34)return 1;
    if(chdir("./cwd-does-not-exist")!=-1||*__errno()!=2)return 2;
    if(chdir("cwd-relative.bin")!=-1||*__errno()!=20)return 3;
    return 0;
}

int runtime_current_cwd(char *output,unsigned capacity) {
    return getcwd(output,capacity)==output?0:-1;
}

double runtime_math(double argument) {
    volatile double value=argument;
    return sin(value)+sqrt(value*value+1.0)+pow(value,3.0);
}

static pthread_mutex_t lock;
static volatile unsigned worker_counter;
static volatile unsigned worker_entered;
static void *worker(void *arg) {
    unsigned count=(unsigned)arg;
    worker_entered=1;
    for(unsigned i=0;i<count;i++) {
        if(pthread_mutex_lock(&lock)!=0)return (void *)0xdead0010;
        worker_counter+=3;
        if(pthread_mutex_unlock(&lock)!=0)return (void *)0xdead0011;
    }
    return (void *)0x10203040;
}

int runtime_thread(void) {
    pthread_t thread;void *returned=0;
    worker_counter=0;worker_entered=0;
    int result=pthread_mutex_init(&lock,0);if(result!=0)return -100-result;
    result=pthread_create(&thread,0,worker,(void *)64);if(result!=0)return -200-result;
    result=pthread_join(thread,&returned);if(result!=0)return -300-result;
    result=pthread_mutex_destroy(&lock);if(result!=0)return -400-result;
    if(worker_entered!=1||worker_counter!=192||returned!=(void *)0x10203040)return -500;
    return 192;
}

/* Authored JNI target: async completion enters real ARM code and updates memory. */
static volatile int callback_count, callback_request, callback_status;
static volatile long long callback_backoff;
void Java_test_Callback_onResult(void *env,void *type,int request,int status,long long backoff) {
    (void)env;(void)type;callback_count++;callback_request=request;callback_status=status;callback_backoff=backoff;
}
int runtime_callback_count(void){return callback_count;}
int runtime_callback_request(void){return callback_request;}
int runtime_callback_status(void){return callback_status;}
long long runtime_callback_backoff(void){return callback_backoff;}

/* Legacy ARM32 signal-mask/setjmp behavior through the real bundled Bionic. */
extern int sigprocmask(int,const unsigned *,unsigned *);
extern int setjmp(void *) __attribute__((returns_twice));
extern void longjmp(void *,int) __attribute__((noreturn));
int runtime_signal_setjmp(void) {
    unsigned original=0,mask=1u<<(10-1),observed=0;
    unsigned long long environment[64];
    if(sigprocmask(2,&mask,&original)!=0)return -1;
    int jumped=setjmp(environment);
    if(jumped==0){mask=1u<<(12-1);if(sigprocmask(2,&mask,0)!=0)return -2;longjmp(environment,37);}
    if(sigprocmask(0,0,&observed)!=0)return -3;
    if(sigprocmask(2,&original,0)!=0)return -4;
    return jumped==37&&observed==(1u<<(10-1))?37:-5;
}
int runtime_raw_sigmask(unsigned number,int how,void *set,void *old,unsigned size) {
    register int r0 __asm__("r0")=how;
    register void *r1 __asm__("r1")=set;
    register void *r2 __asm__("r2")=old;
    register unsigned r3 __asm__("r3")=size;
    register unsigned r7 __asm__("r7")=number;
    __asm__ volatile("svc #0":"+r"(r0):"r"(r1),"r"(r2),"r"(r3),"r"(r7):"memory","cc");
    return r0;
}
static pthread_t signal_thread;
volatile unsigned runtime_signal_thread_before,runtime_signal_thread_after,runtime_signal_thread_done;
static void *signal_worker(void *ignored) {
    (void)ignored;unsigned before=0,after=0,mask=1u<<(12-1);
    if(sigprocmask(0,0,&before)!=0)return (void *)1;
    if(sigprocmask(2,&mask,0)!=0)return (void *)2;
    if(sigprocmask(0,0,&after)!=0)return (void *)3;
    runtime_signal_thread_before=before;runtime_signal_thread_after=after;runtime_signal_thread_done=1;
    return 0;
}
int runtime_signal_thread_start(void) {
    runtime_signal_thread_before=runtime_signal_thread_after=runtime_signal_thread_done=0;
    return pthread_create(&signal_thread,0,signal_worker,0);
}
int runtime_signal_thread_join(void) {
    void *result=(void *)99;int code=pthread_join(signal_thread,&result);return code?code:(int)result;
}

/* ARM statfs64 uses eight-byte alignment and 64-bit filesystem block counters. */
struct runtime_statfs_buffer {
    unsigned type,block_size;
    unsigned long long blocks,free_blocks,available_blocks,files,free_files;
    unsigned fsid[2],name_length,fragment_size,flags,spare[4];
};
_Static_assert(sizeof(struct runtime_statfs_buffer)==88,"ARM statfs64 ABI size");
extern int __statfs64(const char *,unsigned,struct runtime_statfs_buffer *);
unsigned runtime_statfs_size(void){return sizeof(struct runtime_statfs_buffer);}
int runtime_statfs(const char *path,struct runtime_statfs_buffer *output){return __statfs64(path,sizeof(*output),output);}
int runtime_statfs_errno(const char *path,struct runtime_statfs_buffer *output){return __statfs64(path,sizeof(*output),output)<0?*__errno():0;}
unsigned long long runtime_statfs_available(const char *path){
    struct runtime_statfs_buffer data;
    if(__statfs64(path,sizeof(data),&data)!=0)return 0;
    return data.available_blocks*data.fragment_size;
}
int runtime_raw_statfs(const char *path,unsigned size,void *output){
    register const char *r0 __asm__("r0")=path;
    register unsigned r1 __asm__("r1")=size;
    register void *r2 __asm__("r2")=output;
    register unsigned r7 __asm__("r7")=266;
    __asm__ volatile("svc #0":"+r"(r0):"r"(r1),"r"(r2),"r"(r7):"memory","cc");
    return (int)r0;
}
extern int uname(void *);
extern int gethostname(char *,unsigned);
int runtime_uname(void *output){return uname(output);}
int runtime_hostname(char *output,unsigned size){return gethostname(output,size);}

extern int rename(const char *,const char *);
int runtime_save_rename(const char *from,const char *to){return rename(from,to);}

extern int unlink(const char *);
int runtime_unlink(const char *path){return unlink(path);}
