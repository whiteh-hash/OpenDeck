package com.opendeck.app;
public enum Architecture {
 ARM64, ARM32, X86_64, UNKNOWN;
 public static Architecture detect() {
  String a=System.getProperty("os.arch","").toLowerCase(java.util.Locale.ROOT);
  if(a.equals("aarch64")||a.equals("arm64")) return ARM64;
  if(a.startsWith("arm")) return ARM32;
  if(a.equals("x86_64")||a.equals("amd64")) return X86_64;
  return UNKNOWN;
 }
}