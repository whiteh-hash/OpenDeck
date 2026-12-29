package com.opendeck.app;
import java.net.URI;
import java.util.Locale;
public final class RootfsManifest {
 public final URI uri; public final String sha256; public final long expectedBytes;
 public RootfsManifest(URI u,String h,long n){
  if(u==null||!("https".equalsIgnoreCase(u.getScheme()))) throw new IllegalArgumentException("Rootfs must be downloaded over HTTPS");
  if(h==null||!h.toLowerCase(Locale.ROOT).matches("[0-9a-f]{64}")) throw new IllegalArgumentException("A SHA-256 digest is required");
  if(n<0) throw new IllegalArgumentException("Invalid artifact size");
  uri=u;sha256=h.toLowerCase(Locale.ROOT);expectedBytes=n;
 }
}