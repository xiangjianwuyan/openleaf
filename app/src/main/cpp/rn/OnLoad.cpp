#include <DefaultTurboModuleManagerDelegate.h>
#include <FBReactNativeSpec.h>
#include <fbjni/fbjni.h>

// The hand-written host has no autolinked packages. React Native still needs
// its generated Java module provider for DeviceInfo, PlatformConstants, etc.
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
  return facebook::jni::initialize(vm, [] {
    facebook::react::DefaultTurboModuleManagerDelegate::javaModuleProvider =
        &facebook::react::FBReactNativeSpec_ModuleProvider;
  });
}
