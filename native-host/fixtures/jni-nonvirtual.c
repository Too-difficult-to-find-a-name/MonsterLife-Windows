/* Self-authored ARM JNI ABI fixture; no Android headers or original game input. */
typedef __builtin_va_list va_list;
typedef void *object;
typedef object (*get_method_fn)(void *,object,const char *,const char *);
typedef int (*call_nonvirtual_int_v_fn)(void *,object,object,object,va_list);

static int invoke_v(void *env,object receiver,object declared,object method,...) {
    void **table=*(void ***)env;
    va_list args;__builtin_va_start(args,method);
    int result=((call_nonvirtual_int_v_fn)table[80])(env,receiver,declared,method,args);
    __builtin_va_end(args);return result;
}
int jni_nonvirtual_probe(void *env,object receiver,object declared,object other,int mode) {
    void **table=*(void ***)env;
    get_method_fn get=(get_method_fn)table[33];
    object method=get(env,mode==3?other:declared,"check",mode==4?"(I)V":"(IJFDLjava/lang/Object;)I");
    if(mode==5)method=((get_method_fn)table[113])(env,declared,"check","(IJFDLjava/lang/Object;)I");
    if(mode==6)receiver=(object)0;
    if(mode==8){va_list none={0};return ((call_nonvirtual_int_v_fn)table[80])(env,receiver,declared,method,none);}
    return invoke_v(env,receiver,declared,method,7,0x1234567887654321LL,(double)1.25f,2.5,receiver);
}

typedef object (*new_array_fn)(void *,int);
typedef unsigned char *(*critical_fn)(void *,object,void *);
typedef void (*release_fn)(void *,object,void *,int);
typedef void (*delete_ref_fn)(void *,object);
struct local_state {void *env;int (*yield_now)(void);volatile int phase,command,verified;object handle;};
int jni_local_worker(struct local_state *state){
    void *env=state->env;void **table=*(void ***)env;
    object array=((new_array_fn)table[176])(env,8);state->handle=array;
    unsigned char *bytes=((critical_fn)table[222])(env,array,0);bytes[0]=91;
    ((release_fn)table[223])(env,array,bytes,0);
    state->phase=1;while(state->command<1)state->yield_now();
    bytes=((critical_fn)table[222])(env,array,0);state->verified=bytes[0]==91;
    ((release_fn)table[223])(env,array,bytes,0);
    ((delete_ref_fn)table[23])(env,array);
    state->phase=2;while(state->command<2)state->yield_now();
    state->handle=((new_array_fn)table[176])(env,12);state->phase=3;
    return 77; /* Undeleted local must be reclaimed when this real worker exits. */
}
void Java_test_Locals_mainCleanup(void *env,object type){
    (void)type;void **table=*(void ***)env;((new_array_fn)table[176])(env,4);
}
int Java_test_Locals_frames(void *env,object type){
    void **t=*(void ***)env;
    int (*push)(void *,int)=(void *)t[19];object (*pop)(void *,object)=(void *)t[20];
    object (*global)(void *,object)=(void *)t[21],(*local)(void *,object)=(void *)t[25];
    int (*length)(void *,object)=(void *)t[171];
    object class_alias=local(env,type);
    if(!((get_method_fn)t[33])(env,class_alias,"fixtureMethod","()I"))return -5;
    ((delete_ref_fn)t[23])(env,class_alias);
    push(env,0);if(pop(env,0)!=0)return -1;
    push(env,16);object array=((new_array_fn)t[176])(env,8);array=pop(env,array);
    if(length(env,array)!=8)return -2;
    object keep=global(env,array),alias=local(env,array);
    ((delete_ref_fn)t[23])(env,array);if(length(env,alias)!=8)return -3;
    ((delete_ref_fn)t[23])(env,alias);if(length(env,keep)!=8)return -4;
    ((delete_ref_fn)t[22])(env,keep);return 1;
}
