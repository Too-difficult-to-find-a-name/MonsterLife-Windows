package monsterlife;

import com.github.unidbg.AndroidEmulator;
import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.linux.LinuxModule;
import com.github.unidbg.linux.android.AndroidResolver;
import com.github.unidbg.linux.android.dvm.DalvikModule;
import com.github.unidbg.linux.android.dvm.VM;
import com.github.unidbg.memory.MemRegion;
import com.github.unidbg.spi.InitFunctionListener;
import com.google.gson.GsonBuilder;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Staged real-library loader. Loading, constructors, JNI and rendering are separate milestones. */
public final class NativeHost {
    static final String LIB_SHA="c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297";
    public static void ensureReturned(Emulator<?> emulator,String stage){
        StartupTrace.check();
        long pc=emulator.getBackend().reg_read(unicorn.ArmConst.UC_ARM_REG_PC).longValue()&0xffffffffL;
        long expected=(emulator.getReturnAddress()+4)&0xffffffffL;
        if(pc!=expected)throw new IllegalStateException(stage+" did not reach Dynarmic return sentinel: pc="+StartupTrace.hex(pc)+", expected="+StartupTrace.hex(expected));
    }
    static String sha(Path path) throws Exception {
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        try(InputStream stream=Files.newInputStream(path)){byte[] buffer=new byte[1048576];int n;while((n=stream.read(buffer))!=-1)hash.update(buffer,0,n);}
        return HexFormat.of().formatHex(hash.digest());
    }
    private static String audioStatus(List<Map<String,Object>> tracks){
        if(tracks.isEmpty())return "audio idle";
        long writes=tracks.stream().mapToLong(track->((Number)track.getOrDefault("write_calls",0L)).longValue()).sum();
        long accepted=tracks.stream().mapToLong(track->((Number)track.getOrDefault("accepted_bytes",0L)).longValue()).sum();
        return "audio tracks "+tracks.size()+", "+writes+" writes / "+accepted+" bytes";
    }
    static Map<String,Object> moduleInfo(Module m){
        Map<String,Object> row=new LinkedHashMap<>();
        row.put("name",m.name);row.put("base",StartupTrace.hex(m.base));row.put("size",m.size);
        List<Object> regions=new ArrayList<>();
        for(MemRegion r:m.getRegions())regions.add(Map.of("begin",StartupTrace.hex(r.begin),"end",StartupTrace.hex(r.end),"permissions",r.perms,"file_offset",r.offset));
        row.put("segments",regions);
        if(m instanceof LinuxModule linux){
            row.put("remaining_initializers",linux.initFunctionList.size());
            row.put("unresolved_symbols",linux.getUnresolvedSymbol().stream().map(x->{try{return x.getSymbol().getName();}catch(IOException error){throw new UncheckedIOException(error);}}).toList());
        }
        return row;
    }
    public static void main(String[] args) throws Exception {
        if(args.length!=3 || !Set.of("load","jni","game").contains(args[1]))throw new IllegalArgumentException("project-root load|jni|game run-directory");
        Path root=Path.of(args[0]).toAbsolutePath().normalize(), run=Path.of(args[2]).toAbsolutePath().normalize();
        if(!run.startsWith(root.resolve("logs")))throw new IllegalArgumentException("Trace directory must be below project logs");
        Files.createDirectories(run);
        String requested=args[1],stage="input";
        boolean interactive=Boolean.getBoolean("monsterlife.interactive");
        if(interactive&&!requested.equals("game"))throw new IllegalArgumentException("Interactive desktop mode requires stage=game");
        LibraryInputs.Selection inputs=LibraryInputs.select(root,System.getProperty("monsterlife.libraryProfile","original"));
        Path library=inputs.loaded();
        Path apk=root.resolve("original/agmod/payload/Monster_Life_v1.1.5-Mod.agmod.org.apk");
        String before=sha(library);
        if(!inputs.loadedHash().equals(before))throw new IllegalArgumentException("Pinned selected library hash mismatch");
        RelocationAudit relocationAudit=new RelocationAudit(library);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("requested_stage",requested);result.put("library_sha256",before);result.put("first_game_frame",false);
        result.put("interactive_window",interactive);
        result.put("surface_extent",GameStartup.DEFAULT_SURFACE_WIDTH+"x"+GameStartup.DEFAULT_SURFACE_HEIGHT);
        result.put("library_profile",inputs.profile());result.put("original_library_sha256",inputs.originalHash());
        result.put("compatibility_repair_window_bytes",inputs.repairWindowBytes());
        List<Map<String,Object>> initEvents=new ArrayList<>();
        Map<String,Integer> plannedInitializers=new LinkedHashMap<>();
        StrictAndroidEmulator emulator=null;
        GraphicsHost graphics=null;
        GuestGlesModule glModule=null;
        DesktopGameWindow desktopWindow=null;
        GuestEventLoop eventLoop=null;
        PushNotificationService pushService=null;
        GameJni jniAdapter=null;
        VM hostVm=null;
        List<Map<String,Object>> performanceSamples=new ArrayList<>();
        int exit=1;
        try(StartupTrace trace=new StartupTrace(run.resolve("compat-trace.jsonl"))){
            try {
                stage="emulator";
                Path fs=Boolean.getBoolean("monsterlife.isolatedRun")?run.resolve("fs"):root.resolve("runtime/native-host/fs");Files.createDirectories(fs);
                emulator=new StrictAndroidEmulator("com.gameloft.android.ANMP.GloftMKHM",fs.toFile(),List.of(new StrictDynarmicFactory()));
                if(!emulator.getBackend().getClass().getName().contains("Dynarmic"))throw new IllegalStateException("Unexpected CPU backend/fallback");
                emulator.setTimeout(30_000_000L);
                emulator.getSyscallHandler().setEnableThreadDispatcher(true);
                result.put("backend",emulator.getBackend().getClass().getName());
                StartupTrace.record("backend","class",result.get("backend"),"interpreter_fallback_allowed",false);
                emulator.getMemory().addModuleListener((e,m)->{
                    StartupTrace.record("module_mapped","module",moduleInfo(m));
                    if(m.name.equals("libAndroid.so")){
                        result.put("relocation_audit",relocationAudit.verify(e,m));
                        try {
                            Map<String,Object> bindings=relocationAudit.importBindings(root.resolve("research/native/compat-api.json"));
                            Files.writeString(run.resolve("import-bindings.json"),new GsonBuilder().setPrettyPrinting().create().toJson(bindings));
                            result.put("import_bindings",Map.of("count",bindings.get("count"),"relocated_symbol_count",bindings.get("relocated_symbol_count"),"path","import-bindings.json","coverage","bindings only, not exercised interface coverage"));
                        }catch(IOException error){throw new UncheckedIOException(error);}
                    }
                    if(m instanceof LinuxModule linux)plannedInitializers.put(m.name,linux.initFunctionList.size());
                    m.setInitFunctionListener(new InitFunctionListener(){
                        public void onPreCallInitFunction(Module module,long address,int index){
                            Map<String,Object> item=new LinkedHashMap<>();item.put("module",module.name);item.put("address",StartupTrace.hex(address));item.put("index",index);item.put("returned",false);initEvents.add(item);
                            StartupTrace.record("initializer_enter","module",module.name,"address",StartupTrace.hex(address),"index",index);
                        }
                        public void onPostCallInitFunction(Module module,long address,int index){
                            if(address!=0 && address!=0xffffffffL)ensureReturned(e,"initializer "+module.name+"+"+StartupTrace.hex(address-module.base));
                            initEvents.get(initEvents.size()-1).put("returned",true);
                            StartupTrace.record("initializer_return","module",module.name,"address",StartupTrace.hex(address),"index",index);
                        }
                    });
                });
                emulator.getMemory().setLibraryResolver(new AndroidResolver(19));
                emulator.getSyscallHandler().addIOResolver(new GameFiles(root,fs));
                VM vm=emulator.createDalvikVM(apk.toFile());
                hostVm=vm;
                JniExtensions.install(vm,emulator);
                GameJni jni=new GameJni(emulator,vm,root,fs);jniAdapter=jni;vm.setJni(jni);
                GuestEventLoop events=new GuestEventLoop();eventLoop=events;
                jni.setEventLoop(events);
                GuestCallbacks callbacks=new GuestCallbacks(events,emulator,vm);
                pushService=new PushNotificationService(events,(request,status,bundle)->callbacks.callStatic(
                    GameJni.PACKAGE+"PushNotification/C2DMAndroidUtils","nativeCallBack(IILandroid/os/Bundle;)V",request,status,bundle.asDvmObject(vm)));
                jni.setPushService(pushService);
                stage="graphics_host";
                graphics=new GraphicsHost(root.resolve("runtime/android71/sdk/emulator/lib64/gles_angle"),
                    GameStartup.DEFAULT_SURFACE_WIDTH,GameStartup.DEFAULT_SURFACE_HEIGHT);
                jni.setGraphics(graphics);
                // A real GLES host or fail-closed missing adapter, never zero-return GL stubs.
                glModule=new GuestGlesModule(emulator,graphics);
                glModule.state.setTraceSink(event->StartupTrace.record("gles_event","details",event));
                glModule.register(emulator.getMemory());
                stage="load_and_initialize";
                DalvikModule loaded=vm.loadLibrary(library.toFile(),true);
                if(glModule.state.lastFailure!=null)throw new IllegalStateException(glModule.state.lastFailure);
                Module module=loaded.getModule();
                result.put("library_loaded",true);
                result.put("initializers_returned",initEvents.stream().filter(x->Boolean.TRUE.equals(x.get("returned"))).count());
                for(var expected:plannedInitializers.entrySet()){
                    long actual=initEvents.stream().filter(x->expected.getKey().equals(x.get("module"))&&Boolean.TRUE.equals(x.get("returned"))).count();
                    if(actual!=expected.getValue())throw new IllegalStateException("Initializer coverage mismatch for "+expected.getKey()+": "+actual+"/"+expected.getValue());
                }
                if(module instanceof LinuxModule linux && !linux.getUnresolvedSymbol().isEmpty())
                    throw new UnsupportedOperationException("Unresolved game imports remain after relocation: "+linux.getUnresolvedSymbol().size());
                result.put("initialization_returned",true);
                if(!requested.equals("load")){
                    stage="JNI_OnLoad";loaded.callJNI_OnLoad(emulator);
                    ensureReturned(emulator,stage);result.put("jni_onload_returned",true);
                }
                if(requested.equals("game")){
                    stage="game_startup";
                    if(interactive)desktopWindow=new DesktopGameWindow(graphics);
                    GraphicsHost captureHost=graphics;
                    int frameBudget=interactive ? Integer.getInteger("monsterlife.windowTestFrames", Integer.MAX_VALUE-1)
                        : Integer.getInteger("monsterlife.frameBudget",1800);
                    long timeBudget=interactive?0:Long.getLong("monsterlife.runMillis",30000L);
                    if(frameBudget<=0||frameBudget==Integer.MAX_VALUE||(!interactive&&(frameBudget>100000||timeBudget<=0||timeBudget>300000)))throw new IllegalArgumentException("Invalid render budget");
                    PerformanceSampler performance=new PerformanceSampler();
                    DesktopGameWindow liveWindow=desktopWindow;
                    LocalRanchSession localRanch=Boolean.getBoolean("monsterlife.localRanchFriend")
                        ? new LocalRanchSession(emulator,module,root,fs) : null;
                    Path shareDirectory = (Boolean.getBoolean("monsterlife.isolatedRun") ? run : root.resolve("runtime/native-host")).resolve("shares");
                    java.util.function.Consumer<String> shareNotice = message -> {
                        StartupTrace.record("local_share_feedback", "message", message, "interactive", liveWindow != null);
                        if (liveWindow != null) liveWindow.showNotice(message);
                    };
                    LocalShareAlbum album = new LocalShareAlbum(shareDirectory, captureHost::readbackImage, shareNotice);
                    LocalGameShare localShare = Boolean.getBoolean("monsterlife.localShare")
                        ? new LocalGameShare(emulator, module, album::save, shareNotice) : null;
                    LocalWelcomeClaim welcome = Boolean.getBoolean("monsterlife.welcomeLetter")
                        ? new LocalWelcomeClaim(emulator, module, fs) : null;
                    GameStartup.run(emulator,vm,module,root,true,GameStartup.DEFAULT_SURFACE_WIDTH,
                        GameStartup.DEFAULT_SURFACE_HEIGHT,events,frameBudget,timeBudget,frame->{
                        if(localRanch!=null)localRanch.afterFrame(frame);
                        if(localShare!=null)localShare.afterFrame();
                        if(welcome!=null)welcome.afterFrame(frame);
                        result.put("render_frames_returned",frame);
                        Map<String,Object> sample=performance.sample(frame,captureHost.draws,captureHost.calls,
                            jni.audioDiagnostics(),StartupTrace.unimplementedCount());
                        if(sample!=null){
                            performanceSamples.add(sample);
                            StartupTrace.record("performance_sample","sample",sample);
                            try{Files.writeString(run.resolve("performance.jsonl"),new GsonBuilder().create().toJson(sample)+"\n",
                                StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
                            catch(IOException failure){throw new UncheckedIOException("Cannot persist performance sample",failure);}
                            if(liveWindow!=null){
                                double fps=((Number)sample.get("fps")).doubleValue();
                                String audio=audioStatus(jni.audioDiagnostics());
                                liveWindow.updateStatus(String.format(Locale.ROOT,"%.1f FPS   |   %d original draws   |   %s   |   %d unimplemented",
                                    fps,captureHost.draws,audio,StartupTrace.unimplementedCount()));
                            }
                        }
                        if(Boolean.getBoolean("monsterlife.benchmarkPresentation"))captureHost.readbackImage();
                        if(!interactive&&!Boolean.getBoolean("monsterlife.benchmarkPresentation")&&captureHost.draws>0 && (frame<=20||frame%60==0)){
                            try{
                                result.put("latest_frame_capture",captureHost.capture(run.resolve("game-frame-"+frame+".png"),
                                    GameStartup.DEFAULT_SURFACE_WIDTH,GameStartup.DEFAULT_SURFACE_HEIGHT));
                                StartupTrace.record("game_frame_capture","frame",frame,"draw_calls",captureHost.draws);
                            }catch(Exception failure){throw new IllegalStateException("Frame capture failed",failure);}
                        }
                    },jni.threadPriorities(),desktopWindow,jni::needsPcm);
                    ensureReturned(emulator,stage);
                    if(glModule.state.lastFailure!=null)throw new IllegalStateException(glModule.state.lastFailure);
                    if(localRanch!=null)localRanch.finish();
                    result.put("game_startup_returned",true);
                    result.put("interactive_window",interactive);
                    result.put("performance_samples",performanceSamples);
                    // First frame recognition is based on frame capture evidence, not an empty host window.
                    result.put("gles_draw_calls",graphics.draws);
                    if(!interactive){
                        byte[] pixels=graphics.readback();
                        graphics.savePng(run.resolve("game-render-candidate.png"),pixels);
                        boolean nonuniform=false;
                        for(int i=4;i<pixels.length;i+=4){
                            if(pixels[i]!=pixels[0] || pixels[i+1]!=pixels[1] || pixels[i+2]!=pixels[2]){nonuniform=true;break;}
                        }
                        result.put("frame_capture",Map.of("file","game-render-candidate.png","nonuniform",nonuniform,
                            "rgba_sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pixels)),
                            "review_required",true));
                    }
                }
                stage="requested_stage_returned";exit=0;result.put("status","returned");
            } catch(Throwable problem){
                while(problem instanceof java.lang.reflect.InvocationTargetException && problem.getCause()!=null)problem=problem.getCause();
                StartupTrace.failure(stage,problem,emulator);
                result.put("status","blocked");result.put("exception",problem.toString());problem.printStackTrace();
            } finally {
                if(graphics!=null && graphics.draws>0 && !Boolean.TRUE.equals(result.get("interactive_window")) && !result.containsKey("frame_capture")){
                    try{result.put("partial_frame_capture",graphics.capture(run.resolve("partial-game-frame.png"),
                        GameStartup.DEFAULT_SURFACE_WIDTH,GameStartup.DEFAULT_SURFACE_HEIGHT));}
                    catch(Exception failure){result.put("partial_capture_failure",failure.toString());}
                }
                if(glModule!=null){result.put("gles_calls",glModule.state.counts);result.put("gles_failure",glModule.state.lastFailure);result.put("graphics_diagnostics",glModule.state.diagnostics());}
                if(pushService!=null)try{result.put("push_attempts",pushService.attempts());result.put("push_failure_callbacks_returned",pushService.deliveredFailures());pushService.close();}
                    catch(Throwable failure){result.put("push_close_failure",failure.toString());StartupTrace.failure("push_close",failure,emulator);exit=1;}
                if(eventLoop!=null)try{result.put("async_runtime",eventLoop.diagnostics());eventLoop.close();}
                    catch(Throwable failure){result.put("event_loop_close_failure",failure.toString());StartupTrace.failure("event_loop_close",failure,emulator);exit=1;}
                if(jniAdapter!=null)try{result.put("audio",jniAdapter.audioDiagnostics());jniAdapter.closeAudio();}
                    catch(Throwable failure){result.put("audio_close_failure",failure.toString());StartupTrace.failure("audio_close",failure,emulator);exit=1;}
                if(hostVm!=null)try{result.put("jni_local_references",JniExtensions.localReferenceDiagnostics(hostVm));JniExtensions.close(hostVm);}
                    catch(Throwable failure){result.put("jni_close_failure",failure.toString());StartupTrace.failure("jni_close",failure,emulator);exit=1;}
                if(graphics!=null)result.put("gles_draw_calls",graphics.draws);
                result.put("unimplemented_interfaces",StartupTrace.unimplementedSnapshot());
                try{Files.writeString(run.resolve("unimplemented-interfaces.json"),new GsonBuilder().setPrettyPrinting().create().toJson(StartupTrace.unimplementedSnapshot()));}
                catch(IOException failure){result.put("unimplemented_report_failure",failure.toString());}
                result.put("last_stage",stage);result.put("initializers",initEvents);result.put("planned_initializers",plannedInitializers);
                if(emulator!=null){result.put("modules",emulator.getMemory().getLoadedModules().stream().map(NativeHost::moduleInfo).toList());result.put("memory_maps",emulator.getMemory().getMemoryMap().stream().map(Object::toString).toList());}
                result.put("loaded_library_unchanged",before.equals(sha(library)));
                result.put("original_library_unchanged",inputs.originalHash().equals(sha(inputs.original())));
                result.put("library_unchanged",Boolean.TRUE.equals(result.get("loaded_library_unchanged"))&&Boolean.TRUE.equals(result.get("original_library_unchanged")));
                Files.writeString(run.resolve("summary.json"),new GsonBuilder().setPrettyPrinting().create().toJson(result));
                if(desktopWindow!=null)try{desktopWindow.close();}catch(Throwable close){StartupTrace.failure("desktop_window_close",close,emulator);}
                if(graphics!=null)try{graphics.close();}catch(Throwable close){StartupTrace.failure("graphics_close",close,emulator);}
                if(emulator!=null)try{emulator.close();}catch(Throwable close){StartupTrace.failure("emulator_close",close,null);}
            }
        }
        System.out.println(new GsonBuilder().create().toJson(Map.of("status",result.get("status"),"last_stage",result.get("last_stage"),"summary",run.resolve("summary.json").toString())));
        System.exit(exit);
    }
}
