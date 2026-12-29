package com.opendeck.app;
public final class DeviceProfile {
 public final Architecture architecture; public final int sdk;
 public DeviceProfile(Architecture a,int sdk){this.architecture=java.util.Objects.requireNonNull(a);this.sdk=sdk;}
 public boolean supportsKaliArm64(){return architecture==Architecture.ARM64;}
}