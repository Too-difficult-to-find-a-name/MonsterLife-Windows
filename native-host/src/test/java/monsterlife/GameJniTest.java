package monsterlife;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.nio.file.Files;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class GameJniTest {
    private GameJni adapter() { return new GameJni(null,null,Path.of(".")); }
    @Test void offlineBannerCanBeRequestedAndDismissedWithoutAnOffer(){
        GameJni jni=adapter();
        jni.showOfflineBanner(0);
        assertTrue(jni.bannerRequested());
        jni.callStaticVoidMethod(null,null,GameJni.PACKAGE+"Game->showFreeCash()V",null);
        jni.callStaticVoidMethod(null,null,GameJni.PACKAGE+"Game->hideAds()V",null);
        assertFalse(jni.bannerRequested());
    }
    @Test void socialActivityQueryTracksOfflineLaunchLifecycle(){
        GameJni jni=adapter();
        String query=GameJni.PACKAGE+"Game->isGlLiveActive()Z";
        try(GuestEventLoop loop=new GuestEventLoop()){
            jni.setEventLoop(loop);
            assertFalse(jni.callStaticBooleanMethod(null,null,query,null));
            jni.callStaticVoidMethod(null,null,GameJni.PACKAGE+"Game->launchGLive_new(I)V",null);
            assertTrue(jni.callStaticBooleanMethod(null,null,query,null));
            loop.drainDue();
            assertFalse(jni.callStaticBooleanMethod(null,null,query,null));
        }
    }
    @Test void authorizationCallsAreNotInvented() {
        GameJni jni=adapter();
        assertThrows(UnsupportedOperationException.class,()->jni.callStaticBooleanMethod(null,null,
            GameJni.PACKAGE+"Game->activeCredentials()Z",null));
        assertThrows(UnsupportedOperationException.class,()->jni.callStaticIntMethod(null,null,
            GameJni.PACKAGE+"Game->IsGameInstalledBool()I",null));
    }
    @Test void unsupportedGraphicsCapabilityCannotReturnFakeTextureFormat() {
        assertThrows(IllegalStateException.class,()->adapter().callStaticIntMethod(null,null,
            GameJni.PACKAGE+"Game->GetTextureFormat()I",null));
    }
    @Test void pushCredentialRequestCannotPretendToHaveQueuedOrSucceeded() {
        assertThrows(UnsupportedOperationException.class,()->adapter().callStaticIntMethod(null,null,
            GameJni.PACKAGE+"PushNotification/C2DMAndroidUtils->SetOfflineDeviceCredential()I",null));
    }
    @Test void unknownDeviceFieldsFailClosed() {
        assertThrows(UnsupportedOperationException.class,()->adapter().getStaticIntField(null,null,
            "android/os/Build$VERSION->SDK_INT:I"));
    }
    @Test void buildSdkMatchesConfiguredAndroid711Guest(){
        assertEquals(25,adapter().callStaticIntMethod(null,null,GameJni.PACKAGE+"Game->getBuildSDK()I",null));
    }
    @Test void offlineSocialWelcomeFollowsOriginalNullResponsePath(){
        GameJni jni=adapter();
        assertDoesNotThrow(()->jni.callStaticVoidMethod(null,null,GameJni.PACKAGE+"Game->ShowPopupWelcomeUser()V",null));
    }
    @Test void absentDelayedRewardUsesOriginalEmptyPreferencesBranch(@TempDir Path root){
        GameJni jni=new GameJni(null,null,root);
        assertDoesNotThrow(()->jni.callStaticVoidMethod(null,null,GameJni.PACKAGE+"Game->RewardDelayedItems()V",null));
        Path prefs=root.resolve("runtime/native-host/fs/preferences/IGP_Prefs.properties");
        assertFalse(Files.exists(prefs));
    }
    @Test void audioObjectsAndUnobservedMethodsCannotBeFaked() {
        assertThrows(IllegalStateException.class,()->adapter().callIntMethod(null,null,
            "android/media/AudioTrack->getPlayState()I",null));
        assertThrows(UnsupportedOperationException.class,()->adapter().callIntMethod(null,null,
            "android/media/AudioTrack->write([SII)I",null));
    }
    @Test void wallClockUsesRealHostTime() {
        long before=System.currentTimeMillis();
        long value=adapter().callStaticLongMethod(null,null,GameJni.PACKAGE+"Game->GetCurrentTime()J",null);
        assertTrue(before<=value&&value<=System.currentTimeMillis());
    }
    @Test void connectivityAndNameResolutionUseTheSameIsolatedNetworkPolicy() {
        OfflineNameResolver resolver=new OfflineNameResolver();
        assertSame(GuestNetworkPolicy.isolatedOffline(),resolver.networkPolicy());
        assertFalse(resolver.networkPolicy().transportAvailable());
        assertEquals(0,adapter().callStaticIntMethod(null,null,GameJni.PACKAGE+"GameRenderer->IsNetworkOnline()I",null));
        assertThrows(java.net.UnknownHostException.class,()->resolver.resolveHost("example.test"));
    }
    @Test void rendererNeedsRealDimensions() {
        assertThrows(IllegalArgumentException.class,()->GameStartup.run(null,null,null,Path.of("."),true,0,768));
    }
    @Test void freshVirtualIdentityPersistsWithoutOldPlayerData(@TempDir Path root) throws Exception {
        String first=new GameJni(null,null,root).deviceIdentifier();
        assertTrue(first.matches("[a-f0-9]{32}"));
        assertEquals(first,new GameJni(null,null,root).deviceIdentifier());
        assertEquals(first,Files.readString(root.resolve("runtime/native-host/fs/game-data/.nomedia")));
        assertFalse(Files.exists(root.resolve("original")));
    }
    @Test void malformedExistingIdentityIsNotOverwritten(@TempDir Path root) throws Exception {
        Path file=root.resolve("runtime/native-host/fs/game-data/.nomedia");
        Files.createDirectories(file.getParent());Files.writeString(file,"malformed-existing-value");
        assertThrows(IllegalStateException.class,()->new GameJni(null,null,root).deviceIdentifier());
        assertEquals("malformed-existing-value",Files.readString(file));
    }
}
