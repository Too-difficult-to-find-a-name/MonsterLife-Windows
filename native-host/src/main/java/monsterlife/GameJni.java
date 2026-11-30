package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.linux.android.dvm.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.UUID;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.io.InputStream;

/** Narrow host implementation of verified Java glue. Unknown requests fail closed.
 * No billing, authentication, installation-authorization or signature decisions
 * are implemented here. Device strings describe this host, not a spoofed phone.
 */
public final class GameJni extends AbstractJni {
    public static final String PACKAGE="com/gameloft/android/ANMP/GloftMKHM/";
    private final Path project;
    private final Emulator<?> emulator;
    private final GuestNetworkPolicy networkPolicy=GuestNetworkPolicy.isolatedOffline();
    private final GuestThreadPriorities threadPriorities;
    private GraphicsHost graphics;
    private PushNotificationService push;
    private GuestEventLoop eventLoop;
    private OfflineInAppBilling inAppBilling;
    private final List<HostAudioTrack> audioTracks=new ArrayList<>();
    private long audioWriteCalls;
    private int loadingState;
    private String xplayerLanguage="";
    private int keyboardRequired, keyboardReturned;
    private Float cpuMaximumKhz;
    private String deviceIdentifier;
    private String wifiMac;
    private String twitterApiKey="",twitterConsumerKey="",twitterConsumerSecret="";
    private String facebookAppId="";
    // This host entry is a new process: no Android saved-instance Bundle or
    // WasKilled Intent is restored. Original Game.C can only become true when
    // such restoration also accompanies a pending delayed IGP reward.
    private final boolean restoredFromKilledApp=false;
    private final Path filesystem;
    public GameJni(Emulator<?> emulator, VM vm, Path projectRoot) {
        this(emulator,vm,projectRoot,projectRoot.resolve("runtime/native-host/fs"));
    }
    GameJni(Emulator<?> emulator,VM vm,Path projectRoot,Path filesystem){
        this.filesystem=filesystem;
        this.project=projectRoot.toAbsolutePath();
        this.emulator=emulator;
        this.threadPriorities=new GuestThreadPriorities(emulator);
    }
    public void setGraphics(GraphicsHost host) { this.graphics=host; }
    public GuestThreadPriorities threadPriorities(){return threadPriorities;}
    public void setPushService(PushNotificationService service){this.push=service;}
    public void setEventLoop(GuestEventLoop loop){this.eventLoop=loop;this.inAppBilling=new OfflineInAppBilling(loop,networkPolicy);}
    private UnsupportedOperationException unknown(String signature) {
        System.err.println("JNI_UNIMPLEMENTED "+signature);
        StartupTrace.unimplemented("JNI",signature,"No verified host adapter for this method signature");
        UnsupportedOperationException error=new UnsupportedOperationException("JNI interface not implemented: "+signature);
        StartupTrace.failure("jni",error,emulator);
        return error;
    }
    private IllegalStateException unavailable(String message) {
        IllegalStateException error=new IllegalStateException(message);
        StartupTrace.failure("jni_precondition",error,emulator);return error;
    }
    private boolean is(String signature,String method) { return signature.equals(PACKAGE+"Game->"+method); }
    private StringObject text(BaseVM vm,String value) { return new StringObject(vm,value); }
    private String checkedObb(String name) {
        if(!Files.isRegularFile(project.resolve("original/agmod/payload").resolve(name)))
            throw unavailable("Missing local OBB: "+name);
        return name;
    }
    /** The observed Android glue already falls back to a persisted random UUID
     * when telephone/serial/Android identifiers are unavailable. This host has
     * none of those Android identities and never imports a user's credential. */
    synchronized String deviceIdentifier() {
        if(deviceIdentifier!=null)return deviceIdentifier;
        Path file=filesystem.resolve("game-data/.nomedia");
        try {
            Files.createDirectories(file.getParent());
            if(!Files.exists(file))Files.writeString(file,UUID.randomUUID().toString().replace("-",""),
                StandardCharsets.US_ASCII,StandardOpenOption.CREATE_NEW);
            String value=Files.readString(file,StandardCharsets.US_ASCII).trim();
            if(!value.matches("[a-fA-F0-9]{32}"))throw unavailable("Invalid local virtual-device UUID; existing file preserved");
            deviceIdentifier=value;
            StartupTrace.record("virtual_device_identifier","source","persisted UUID fallback already present in original Java glue",
                "credential_imported",false,"file","runtime/native-host/fs/game-data/.nomedia");
            return value;
        } catch(IOException error) {throw unavailable("Virtual-device UUID persistence failed: "+error.getClass().getSimpleName());}
    }
    private synchronized String wifiMac() {
        if(wifiMac!=null)return wifiMac;
        try {
            String windows=System.getenv("SystemRoot");
            if(windows==null)throw new IOException("SystemRoot unavailable");
            Path shell=Path.of(windows,"System32","WindowsPowerShell","v1.0","powershell.exe");
            Process process=new ProcessBuilder(shell.toString(),"-NoProfile","-NonInteractive","-Command",
                "(Get-NetAdapter -Physical | Where-Object { $_.InterfaceType -eq 71 -and $_.Status -eq 'Up' } | Select-Object -First 1).MacAddress")
                .redirectErrorStream(true).start();
            if(!process.waitFor(10,TimeUnit.SECONDS)){process.destroyForcibly();throw new IOException("Wi-Fi query timeout");}
            String value=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8).trim();
            if(process.exitValue()!=0||!value.matches("(?i)[0-9a-f]{2}(-[0-9a-f]{2}){5}"))
                throw unavailable("No valid active physical Wi-Fi address; no fabricated MAC fallback");
            wifiMac=value.replace('-',':').toLowerCase(Locale.ROOT);
            // Do not publish or log the hardware address itself.
            StartupTrace.record("host_wifi_address","available",true,"source","active physical IEEE 802.11 Windows adapter",
                "value_logged",false);
            return wifiMac;
        }catch(IOException error){throw unavailable("Wi-Fi information query failed: "+error.getClass().getSimpleName());}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw unavailable("Wi-Fi information query interrupted");}
    }
    private DvmObject<?> staticObject(BaseVM vm,String signature,VarArg args) {
        System.out.println("JNI_CALL "+signature);
        if(signature.equals(PACKAGE+"iab/InAppBilling->getData(Landroid/os/Bundle;)Landroid/os/Bundle;")){
            DvmObject<?> request=args.getObjectArg(0);
            if(request==null||!(request.getValue() instanceof GuestBundle bundle)||inAppBilling==null)
                throw unavailable("InAppBilling.getData requires an initialized guest event loop and Bundle");
            StartupTrace.record("iab_get_data_request","bundle_shape",bundle.diagnosticShape());
            return inAppBilling.getData(bundle,requestCopy->eventLoop.invokeGuest("iab.catalog.complete",()->finishEmptyCatalog(vm,requestCopy))).asDvmObject(vm);
        }
        if(push!=null&&signature.equals(PACKAGE+"PushNotification/C2DMAndroidUtils->GetBundleData()Landroid/os/Bundle;")) {
            GuestBundle payload=push.notifications().launchBundle();return payload==null?null:payload.asDvmObject(vm);
        }
        if(push!=null&&signature.equals(PACKAGE+"PushNotification/C2DMAndroidUtils->SendPushToMyself(Landroid/os/Bundle;Ljava/lang/String;Ljava/lang/String;Z)Ljava/lang/String;")){
            DvmObject<?> object=args.getObjectArg(0);
            if(object==null||!(object.getValue() instanceof GuestBundle))throw unknown(signature+" (unsupported Bundle value)");
            GuestBundle payload=(GuestBundle)object.getValue();
            String raw=args.getObjectArg(1)==null?null:String.valueOf(args.getObjectArg(1).getValue());
            int seconds=1;try{if(raw!=null&&!raw.isEmpty())seconds=Integer.parseInt(raw);}catch(NumberFormatException ignored){seconds=0;}
            if(seconds<=0){StartupTrace.record("local_notification_rejected","reason","invalid_delay");return text(vm,"");}
            if(seconds>86400){
                // Original Java takes the remote branch only after local-delay
                // checks, then reports missing UserIDToken as error 1002 and
                // returns its explicit error sentinel. Never create/send a token.
                push.recordOriginalError(2,1002);
                StartupTrace.record("remote_push_unavailable","request",2,"reason","no local push token configured",
                    "network_request",false,"credential_created",false);
                return text(vm,"e");
            }
            return text(vm,push.notifications().scheduleLocalNext(seconds*1000L,payload));
        }
        if(signature.equals(PACKAGE+"GLUtils/SUtils->getSaveFolder()Ljava/lang/String;"))
            return text(vm,GameFiles.SAVE_DIRECTORY);
        if(is(signature,"GetMainObbName()Ljava/lang/String;"))
            return text(vm,checkedObb("main.111.com.gameloft.android.ANMP.GloftMKHM.obb"));
        if(is(signature,"GetPatchObbName()Ljava/lang/String;"))
            return text(vm,checkedObb("patch.1159.com.gameloft.android.ANMP.GloftMKHM.obb"));
        if(is(signature,"GetExtraObbName()Ljava/lang/String;")) {
            // ExtraFile is absent from this isolated ExpansionPrefs configuration;
            // SUtils.getPreferenceString(key,prefs) uses an empty string default.
            StartupTrace.record("optional_expansion","configured",false,"preference","ExpansionPrefs/ExtraFile");
            return text(vm,"");
        }
        if(is(signature,"GetObbPath()Ljava/lang/String;"))
            return text(vm,"/sdcard/Android/obb/com.gameloft.android.ANMP.GloftMKHM/");
        if(is(signature,"getOBBFolder()Ljava/lang/String;"))
            return text(vm,"/sdcard/Android/obb/com.gameloft.android.ANMP.GloftMKHM");
        if(is(signature,"getSDFolder()Ljava/lang/String;"))
            return text(vm,"/sdcard/gameloft/games/GloftMKHM");
        if(is(signature,"GetPhoneManufacturer()Ljava/lang/String;")) return text(vm,"Windows host");
        if(is(signature,"GetPhoneModel()Ljava/lang/String;")) return text(vm,System.getProperty("os.arch"));
        if(is(signature,"GetPhoneCPUName()Ljava/lang/String;")) return text(vm,System.getProperty("os.arch"));
        if(is(signature,"GetPhoneFirmware()Ljava/lang/String;")) return text(vm,System.getProperty("os.name")+" "+System.getProperty("os.version"));
        if(is(signature,"GetPhoneGPUName()Ljava/lang/String;")) {
            if(graphics==null) throw unavailable("GL renderer requested before real EGL context");
            return text(vm,graphics.string(0x1f01));
        }
        if(is(signature,"getLocalCountry()Ljava/lang/String;")) return text(vm,Locale.getDefault().getCountry());
        if(is(signature,"getIdentifier()Ljava/lang/String;"))return text(vm,deviceIdentifier());
        if(is(signature,"GetPhoneMAC()Ljava/lang/String;"))return text(vm,wifiMac());
        throw unknown(signature);
    }
    @Override public DvmObject<?> callStaticObjectMethod(BaseVM vm,DvmClass c,String signature,VarArg args) { return staticObject(vm,signature,args); }
    @Override public DvmObject<?> callStaticObjectMethodV(BaseVM vm,DvmClass c,String signature,VaList args) { return staticObject(vm,signature,args); }
    private int staticInt(String signature,VarArg args) {
        if(signature.equals(PACKAGE+"iab/InAppBilling->getTotalItems()I") && inAppBilling!=null)
            return inAppBilling.itemCount();

        System.out.println("JNI_CALL "+signature);
        if(signature.equals(PACKAGE+"GameRenderer->IsNetworkOnline()I")) {
            StartupTrace.record("guest_network_status","policy",networkPolicy.mode(),"wifi_enabled",networkPolicy.wifiEnabled(),
                "active_network_connected",networkPolicy.activeNetworkConnected(),"online",networkPolicy.networkOnlineCode());
            return networkPolicy.networkOnlineCode();
        }
        if(signature.equals("android/media/AudioTrack->getNativeOutputSampleRate(I)I"))
            return HostAudioTrack.nativeOutputSampleRate(args.getIntArg(0));
        if(signature.equals("android/media/AudioTrack->getMinBufferSize(III)I"))
            return HostAudioTrack.minBufferSize(args.getIntArg(0),args.getIntArg(1),args.getIntArg(2));
        if(is(signature,"getIsRestoredFromKilledApp()I")) {
            StartupTrace.record("host_activity_lifecycle","launch","cold","saved_activity_restored",restoredFromKilledApp);
            return restoredFromKilledApp?1:0;
        }
        if(push!=null && signature.equals(PACKAGE+"PushNotification/C2DMAndroidUtils->SetOfflineDeviceCredential()I"))return push.setOfflineDeviceCredential();
        if(push!=null && signature.equals(PACKAGE+"PushNotification/C2DMAndroidUtils->getErrorCode(I)I"))return push.getErrorCode(args.getIntArg(0));
        if(push!=null && signature.equals(PACKAGE+"PushNotification/C2DMAndroidUtils->HasPushNotification()I")) {
            boolean pending=push.notifications().hasPushNotification();
            StartupTrace.record("notification_launch_query","pending",pending,"source","actual host launch-notification state");
            return pending?1:0;
        }
        if(is(signature,"getManufacture()I")) return 0; // Verified Java fallback for unlisted vendors.
        if(is(signature,"getBuildSDK()I"))return 25; // Configured Android 7.1.1 reference profile (API 25).
        if(is(signature,"GetPhoneLanguage()I")) {
            String language=Locale.getDefault().getLanguage();
            return switch(language) { case "fr"->1;case "de"->2;case "es"->3;case "it"->4;
                case "ja"->6;case "ru"->7;case "ko"->8;case "zh"->Locale.getDefault().getCountry().equals("CN")?9:0;default->0; };
        }
        if(is(signature,"GetTextureFormat()I")) {
            if(graphics==null) throw unavailable("Texture query requires actual EGL capabilities");
            String extensions=graphics.string(0x1f03);
            if(extensions.contains("GL_IMG_texture_compression_pvrtc"))return 1;
            if(extensions.contains("GL_AMD_compressed_ATC_texture"))return 2;
            if(extensions.contains("GL_EXT_texture_compression_dxt1"))return 3;
            if(extensions.contains("GL_OES_compressed_ETC1_RGB8_texture"))return 4;
            return 0; // Actual absence of these extensions, matching the Java initial state.
        }
        if(signature.equals(PACKAGE+"GameRenderer->isKeyboardRequired()I")) return keyboardRequired;
        if(signature.equals(PACKAGE+"GameRenderer->isReturnkeyboard()I")) return keyboardReturned;
        throw unknown(signature);
    }
    @Override public int callStaticIntMethod(BaseVM vm,DvmClass c,String signature,VarArg args) { return staticInt(signature,args); }
    @Override public int callStaticIntMethodV(BaseVM vm,DvmClass c,String signature,VaList args) { return staticInt(signature,args); }
    private long staticLong(String signature) {
        if(is(signature,"GetCurrentTime()J")||signature.equals("java/lang/System->currentTimeMillis()J"))return System.currentTimeMillis();
        throw unknown(signature);
    }
    @Override public long callStaticLongMethod(BaseVM vm,DvmClass c,String signature,VarArg args) { return staticLong(signature); }
    @Override public long callStaticLongMethodV(BaseVM vm,DvmClass c,String signature,VaList args) { return staticLong(signature); }
    /** Android Java reads cpuinfo_max_freq (kHz); Windows CIM exposes MHz. */
    private synchronized float cpuMaximumKhz() {
        if(cpuMaximumKhz!=null)return cpuMaximumKhz;
        try {
            String windows=System.getenv("SystemRoot");
            if(windows==null)throw new IOException("SystemRoot unavailable");
            Path shell=Path.of(windows,"System32","WindowsPowerShell","v1.0","powershell.exe");
            Process process=new ProcessBuilder(shell.toString(),"-NoProfile","-NonInteractive","-Command",
                "(Get-CimInstance Win32_Processor | Measure-Object -Property MaxClockSpeed -Maximum).Maximum")
                .redirectErrorStream(true).start();
            if(!process.waitFor(10,TimeUnit.SECONDS)) {process.destroyForcibly();throw new IOException("CIM timeout");}
            String text=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8).trim();
            if(process.exitValue()!=0)throw new IOException("CIM exit "+process.exitValue());
            long mhz=Long.parseLong(text);
            if(mhz<=0||mhz>100000)throw unavailable("Invalid CIM MaxClockSpeed");
            cpuMaximumKhz=(float)(mhz*1000L);
            StartupTrace.record("host_cpu_frequency","source","Win32_Processor.MaxClockSpeed MHz -> kHz",
                "available",true,"value_khz",cpuMaximumKhz);
        } catch(IOException missing) {
            // The observed Java reader leaves its zero-initialized field unchanged
            // on I/O/parsing failure. Record that absence rather than invent a speed.
            cpuMaximumKhz=0f;
            StartupTrace.record("host_cpu_frequency","available",false,"value_khz",0,
                "fallback","original Java information-query I/O failure semantics","reason",missing.toString());
        } catch(InterruptedException interrupted) {
            Thread.currentThread().interrupt();throw unavailable("Interrupted CPU information query");
        } catch(NumberFormatException malformed) {
            throw unavailable("Malformed CPU information query result");
        }
        return cpuMaximumKhz;
    }
    @Override public float callStaticFloatMethod(BaseVM vm,DvmClass c,String signature,VarArg args) {
        if(is(signature,"GetPhoneCPUFreq()F"))return cpuMaximumKhz();
        throw unknown(signature);
    }
    private boolean socialLaunchPending;
    private boolean bannerRequested;
    void showOfflineBanner(int language){
        bannerRequested=true;
        StartupTrace.record("offline_banner_requested","language",language,"creative_available",false);
    }
    boolean bannerRequested(){return bannerRequested;}
    private void staticVoid(String signature,VarArg args) {
        if(!networkPolicy.transportAvailable()){
            if(is(signature,"launchGLive_new(I)V")){
                if(!socialLaunchPending){
                    if(eventLoop==null)throw unavailable("Missing activity dispatcher");
                    socialLaunchPending=true;
                    eventLoop.post("social.offline",()->{
                        socialLaunchPending=false;
                        StartupTrace.record("social_activity_unavailable","transport",networkPolicy.mode());
                    });
                }
                return;
            }
            if(is(signature,"launchWelcomeScr(I)V")){
                StartupTrace.record("offline_welcome_splash_closed","reason","ad server unavailable");
                return;
            }
            if(is(signature,"showAds(I)V")){showOfflineBanner(args.getIntArg(0));return;}
            if(is(signature,"hideAds()V")){bannerRequested=false;StartupTrace.record("offline_banner_hidden");return;}
            if(is(signature,"showFreeCash()V")){StartupTrace.record("offline_offer_unavailable");return;}
        }
        System.out.println("JNI_CALL "+signature);
        if(is(signature,"RewardDelayedItems()V")){
            Path preferences=filesystem.resolve("preferences/IGP_Prefs.properties");
            Properties stored=new Properties();
            try(InputStream input=Files.exists(preferences)?Files.newInputStream(preferences):null){
                if(input!=null)stored.load(input);
            }catch(IOException failure){throw unavailable("IGP preference read failed: "+failure.getClass().getSimpleName());}
            String reward=stored.getProperty("DELAYED_REWARD_ID");
            if(reward==null||reward.equals("-1")){
                StartupTrace.record("delayed_igp_rewards","pending",false,"source",preferences.toString());return;
            }
            throw unknown(signature+" (pending reward needs original IGP service and verified local state)");
        }
        if(signature.equals("android/os/Process->setThreadPriority(I)V")){
            threadPriorities.setCurrent(args.getIntArg(0));return;
        }
        if(signature.equals(PACKAGE+"glsociallib/twitter/TwitterAndroidGLSocialLib->SetApiKey(Ljava/lang/String;)V")){
            DvmObject<?> value=args.getObjectArg(0);twitterApiKey=value==null?null:value.getValue().toString();return;
        }
        if(signature.equals(PACKAGE+"glsociallib/twitter/TwitterAndroidGLSocialLib->SetConsumerKey(Ljava/lang/String;)V")){
            DvmObject<?> value=args.getObjectArg(0);twitterConsumerKey=value==null?null:value.getValue().toString();return;
        }
        if(signature.equals(PACKAGE+"glsociallib/twitter/TwitterAndroidGLSocialLib->SetConsumerSecret(Ljava/lang/String;)V")){
            DvmObject<?> value=args.getObjectArg(0);twitterConsumerSecret=value==null?null:value.getValue().toString();return;
        }
        if(signature.equals(PACKAGE+"glsociallib/facebook/FacebookAndroidGLSocialLib->SetAppId(Ljava/lang/String;)V")){
            DvmObject<?> value=args.getObjectArg(0);facebookAppId=value==null?null:value.getValue().toString();return;
        }
        if(is(signature,"ShowPopupWelcomeUser()V")){
            if(!networkPolicy.transportAvailable()){
                // The observed Java worker maps a failed/null HTTP response to "0"
                // and returns before creating a popup. Keep the offline failure.
                StartupTrace.record("guest_social_welcome","network","offline","http_response",null,
                    "original_null_response_mapped_to","0","popup_created",false);
                return;
            }
            throw unknown(signature); // No online social service is implemented.
        }
        if(push!=null&&signature.equals(PACKAGE+"PushNotification/C2DMAndroidUtils->ResetNotificationStatus()V")) {
            push.notifications().resetNotificationStatus();return;
        }
        if(push!=null&&signature.equals(PACKAGE+"PushNotification/C2DMAndroidUtils->CancelAll(Z)V")) {
            push.cancelAllNotifications(args.getIntArg(0)!=0);return;
        }
        if(signature.equals(PACKAGE+"GLUtils/XPlayer->setGameLanguage(I)V")) {
            int code=args.getIntArg(0);
            String[] languageCodes={"en","fr","de","es","it","br","jp","ru","ko","zh"};
            xplayerLanguage=code>=0&&code<languageCodes.length?languageCodes[code]:"en";
            StartupTrace.record("xplayer_language","requested_code",code,"language",xplayerLanguage);
            return;
        }
        if(is(signature,"PrintDebug(Ljava/lang/String;)V")) {
            System.out.println("GAME_DEBUG "+args.getObjectArg(0).getValue()); return;
        }
        if(is(signature,"SetIsLoading(I)V")) { loadingState=args.getIntArg(0); return; }
        throw unknown(signature);
    }
    @Override public void callStaticVoidMethod(BaseVM vm,DvmClass c,String signature,VarArg args) { staticVoid(signature,args); }
    @Override public void callStaticVoidMethodV(BaseVM vm,DvmClass c,String signature,VaList args) { staticVoid(signature,args); }
    private boolean staticBoolean(String signature) {
        // Both methods are literal false in the examined Java glue. These do
        // Their constant results are independent of a requested social launch.
        if(is(signature,"isGlLiveActive()Z"))return socialLaunchPending;
        if(is(signature,"isGlLiveOpen()Z")||is(signature,"isNeedGcOnFrame()Z"))return false;
        throw unknown(signature);
    }
    @Override public boolean callStaticBooleanMethod(BaseVM vm,DvmClass c,String signature,VarArg args) { return staticBoolean(signature); }
    @Override public boolean callStaticBooleanMethodV(BaseVM vm,DvmClass c,String signature,VaList args) { return staticBoolean(signature); }
    @Override public DvmObject<?> getStaticObjectField(BaseVM vm,DvmClass c,String signature) { throw unknown(signature); }
    @Override public int getStaticIntField(BaseVM vm,DvmClass c,String signature) { throw unknown(signature); }
    @Override public DvmObject<?> newObject(BaseVM vm,DvmClass c,String signature,VarArg args) {
        if(signature.equals("android/media/AudioTrack-><init>(IIIIII)V")) {
            StartupTrace.record("jni_audio_construct_enter","stream_type",args.getIntArg(0),"rate",args.getIntArg(1),
                "channel_config",args.getIntArg(2),"encoding",args.getIntArg(3),"buffer_bytes",args.getIntArg(4),
                "mode",args.getIntArg(5),"host_thread",Thread.currentThread().getName());
            HostAudioTrack track=new HostAudioTrack(args.getIntArg(0),args.getIntArg(1),args.getIntArg(2),
                args.getIntArg(3),args.getIntArg(4),args.getIntArg(5));
            audioTracks.add(track);
            StartupTrace.record("jni_audio_construct_return","audio",track.diagnostics());
            return c.newObject(track);
        }
        if(signature.equals("android/content/Intent-><init>()V"))return c.newObject(new GuestIntent());
        if(signature.equals("android/os/Bundle-><init>()V"))return c.newObject(new GuestBundle());throw unknown(signature);
    }
    @Override public DvmObject<?> newObjectV(BaseVM vm,DvmClass c,String signature,VaList args) { return newObject(vm,c,signature,args); }
    private GuestBundle bundle(DvmObject<?> object,String signature){if(object!=null&&object.getValue() instanceof GuestBundle b)return b;throw unknown(signature);}
    private HostAudioTrack audio(DvmObject<?> object,String signature){
        if(object!=null&&object.getValue() instanceof HostAudioTrack track)return track;
        throw unavailable("AudioTrack receiver is not a live host AudioTrack: "+signature);
    }
    private GuestBundle sendBillingBundle(VM vm,GuestBundle message){
        DvmObject<?> reply=vm.resolveClass(PACKAGE+"iab/InAppBilling").callStaticJniMethodObject(emulator,
            "nativeSendData(Landroid/os/Bundle;)Landroid/os/Bundle;",message.asDvmObject(vm));
        NativeHost.ensureReturned(emulator,"InAppBilling.nativeSendData");
        StartupTrace.check();
        return reply==null?null:bundle(reply,"nativeSendData reply");
    }
    private String billingKey(VM vm,int id){
        GuestBundle reply=sendBillingBundle(vm,new GuestBundle().putInt("O",0).putInt("I",id));
        String key=reply==null?null:reply.getString("R");
        if(key==null)throw new IllegalStateException("Missing IAB field "+id);
        return key;
    }
    private void finishEmptyCatalog(VM vm,GuestBundle request){
        GuestBundle completion=new GuestBundle().putInt(billingKey(vm,34),4);
        for(int field:new int[]{38,39,42,40}){
            String key=billingKey(vm,field),value=request.getString(key);
            completion.putBytes(key,value==null?null:value.getBytes(StandardCharsets.UTF_8));
        }
        // Original list worker reports completion even when its item loop was empty.
        completion.putInt(billingKey(vm,36),1).putInt(billingKey(vm,35),0);
        sendBillingBundle(vm,completion);
        StartupTrace.record("iab_empty_catalog_returned","item_count",0);
    }
    private String key(VarArg args){return (String)args.getObjectArg(0).getValue();}
    @Override public DvmObject<?> callObjectMethod(BaseVM vm,DvmObject<?> o,String signature,VarArg args) {
        if(signature.equals("android/os/Bundle->getString(Ljava/lang/String;)Ljava/lang/String;")){String value=bundle(o,signature).getString(key(args));return value==null?null:new StringObject(vm,value);}
        if(signature.equals("android/os/Bundle->getByteArray(Ljava/lang/String;)[B")){byte[] value=bundle(o,signature).getBytes(key(args));return value==null?null:new com.github.unidbg.linux.android.dvm.array.ByteArray(vm,value);}
        throw unknown(signature);
    }
    @Override public DvmObject<?> callObjectMethodV(BaseVM vm,DvmObject<?> o,String signature,VaList args) { return callObjectMethod(vm,o,signature,args); }
    @Override public int callIntMethod(BaseVM vm,DvmObject<?> o,String signature,VarArg args) {
        if(signature.equals("android/media/AudioTrack->write([BII)I")) {
            DvmObject<?> array=args.getObjectArg(0);
            if(array==null||!(array.getValue() instanceof byte[]))throw unavailable("AudioTrack.write requires an actual byte array");
            long sequence=++audioWriteCalls;
            if(sequence<=4)StartupTrace.record("jni_audio_write_enter","call",sequence,"offset",args.getIntArg(1),
                "requested_bytes",args.getIntArg(2),"array_bytes",((byte[])array.getValue()).length,
                "host_thread",Thread.currentThread().getName(),"pcm_logged",false);
            int accepted=audio(o,signature).write((byte[])array.getValue(),args.getIntArg(1),args.getIntArg(2));
            if(sequence<=4)StartupTrace.record("jni_audio_write_return","call",sequence,"accepted_bytes",accepted,"pcm_logged",false);
            return GuestThreadPump.yieldAfterHostWrite(emulator,accepted);
        }
        if(signature.equals("android/media/AudioTrack->getPlayState()I"))return audio(o,signature).getPlayState();
        if(signature.equals("android/os/Bundle->getInt(Ljava/lang/String;)I"))return bundle(o,signature).getInt(key(args));
        if(signature.equals("android/os/Bundle->getInt(Ljava/lang/String;I)I"))return bundle(o,signature).getInt(key(args),args.getIntArg(1));
        throw unknown(signature);
    }
    @Override public int callIntMethodV(BaseVM vm,DvmObject<?> o,String signature,VaList args) { return callIntMethod(vm,o,signature,args); }
    @Override public long callLongMethod(BaseVM vm,DvmObject<?> o,String signature,VarArg args) {
        if(signature.equals("android/os/Bundle->getLong(Ljava/lang/String;)J"))return bundle(o,signature).getLong(key(args));
        if(signature.equals("android/os/Bundle->getLong(Ljava/lang/String;J)J"))return bundle(o,signature).getLong(key(args),args.getLongArg(1));
        throw unknown(signature);
    }
    @Override public long callLongMethodV(BaseVM vm,DvmObject<?> o,String signature,VaList args) {return callLongMethod(vm,o,signature,args);}
    @Override public boolean callBooleanMethod(BaseVM vm,DvmObject<?> o,String signature,VarArg args) {
        if(signature.equals("android/os/Bundle->containsKey(Ljava/lang/String;)Z"))return bundle(o,signature).containsKey(key(args));throw unknown(signature);
    }
    @Override public boolean callBooleanMethodV(BaseVM vm,DvmObject<?> o,String signature,VaList args){return callBooleanMethod(vm,o,signature,args);}
    @Override public void callVoidMethod(BaseVM vm,DvmObject<?> o,String signature,VarArg args) {
        if(signature.equals("android/media/AudioTrack->play()V")){audio(o,signature).play();return;}
        if(signature.equals("android/media/AudioTrack->pause()V")){audio(o,signature).pause();return;}
        if(signature.equals("android/media/AudioTrack->stop()V")){audio(o,signature).stop();return;}
        if(signature.equals("android/media/AudioTrack->release()V")){
            audio(o,signature).release();return;
        }
        if(signature.equals("android/os/Bundle->clear()V")){bundle(o,signature).clear();return;}
        if(signature.equals("android/os/Bundle->putInt(Ljava/lang/String;I)V")){bundle(o,signature).putInt(key(args),args.getIntArg(1));return;}
        if(signature.equals("android/os/Bundle->putLong(Ljava/lang/String;J)V")){bundle(o,signature).putLong(key(args),args.getLongArg(1));return;}
        if(signature.equals("android/os/Bundle->putString(Ljava/lang/String;Ljava/lang/String;)V")){DvmObject<?> value=args.getObjectArg(1);bundle(o,signature).putString(key(args),value==null?null:(String)value.getValue());return;}
        if(signature.equals("android/os/Bundle->putByteArray(Ljava/lang/String;[B)V")){DvmObject<?> value=args.getObjectArg(1);bundle(o,signature).putBytes(key(args),value==null?null:(byte[])value.getValue());return;}
        throw unknown(signature);
    }
    @Override public void callVoidMethodV(BaseVM vm,DvmObject<?> o,String signature,VaList args) { callVoidMethod(vm,o,signature,args); }
    public int loadingState() { return loadingState; }
    boolean needsPcm(){return audioTracks.stream().anyMatch(HostAudioTrack::needsPcm);}
    public List<Map<String,Object>> audioDiagnostics(){
        List<Map<String,Object>> result=new ArrayList<>();
        for(HostAudioTrack track:audioTracks)result.add(track.diagnostics());
        return result;
    }
    /** Host teardown must release real audio devices even if guest startup fails. */
    public void closeAudio(){
        for(HostAudioTrack track:new ArrayList<>(audioTracks))track.release();
        audioTracks.clear();
    }
}
