package com.opendeck.app;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.function.Consumer;

public final class InstallCoordinator {
 private final RootfsLayout layout; private final SquashFsExtractor extractor; private final RootfsValidator validator; private final ArtifactSource downloader; private final Architecture hostArchitecture; private final Sha256Verifier verifier;
 private final AtomicRootfsActivator activator; private final InstallJournal journal;
 public InstallCoordinator(RootfsLayout l){this(l,new ArtifactDownloader(),Architecture.detect());}
 public InstallCoordinator(RootfsLayout l,ArtifactSource source,Architecture architecture){layout=l;downloader=source;hostArchitecture=architecture;verifier=new Sha256Verifier();extractor=new SquashFsExtractor(16L*1024*1024*1024,500000);validator=new RootfsValidator();activator=new AtomicRootfsActivator();journal=new InstallJournal(l.journal);}

 /** Retained downloader-based API for existing integrations and regression tests. */
 public InstallResult install(InstallPlan plan,Consumer<InstallProgress> observer)throws IOException{
  layout.create();try(OperationLock lock=OperationLock.acquire(layout.base.resolve("install.lock"))){
   emit(observer,InstallState.PREFLIGHT,0,0,"Checking device and storage");if(hostArchitecture!=Architecture.ARM64)throw new IOException("Kali ARM64 requires an ARM64 Android device");
   journal.write(InstallState.PREFLIGHT,"preflight");Path archive=layout.downloads.resolve("kali-live-arm64.iso");
   // A completed download is an installation input, not disposable cache. Validate it
   // once and reuse it when the rootfs is reinstalled; partial files still go through
   // the downloader so its resume logic remains in control.
   boolean verifiedCache=Files.isRegularFile(archive)
    &&(plan.manifest.expectedBytes==0||Files.size(archive)==plan.manifest.expectedBytes)
    &&verifier.digest(archive).equalsIgnoreCase(plan.manifest.sha256);
   if(!verifiedCache){
    emit(observer,InstallState.DOWNLOADING,0,plan.manifest.expectedBytes,"Downloading rootfs");
    downloader.download(plan.manifest,archive,(n,t)->emit(observer,InstallState.DOWNLOADING,n,t,"Downloading rootfs"));
   }
   journal.write(InstallState.VERIFYING,"sha256");
   emit(observer,InstallState.VERIFYING,verifiedCache?Files.size(archive):0,plan.manifest.expectedBytes,
    verifiedCache?"Using verified cached ISO":"Verifying SHA-256");
   if(!verifiedCache)verifier.verify(archive,plan.manifest.sha256);
   AtomicRootfsActivator.deleteTree(layout.staging);Files.createDirectories(layout.staging);journal.write(InstallState.EXTRACTING,"ISO9660/live/filesystem.squashfs");
   emit(observer,InstallState.EXTRACTING,0,0,"Reading live/filesystem.squashfs from Kali Live ISO");
   try(java.nio.channels.FileChannel channel=java.nio.channels.FileChannel.open(archive,StandardOpenOption.READ)){
    extractor.extract(new Iso9660Reader(ByteSource.of(channel)).open("live/filesystem.squashfs"),layout.staging);
   }
   journal.write(InstallState.VALIDATING,"rootfs contract");emit(observer,InstallState.VALIDATING,0,0,"Validating Kali ARM64 rootfs");validator.validate(layout.staging);
   journal.write(InstallState.ACTIVATING,"atomic switch");emit(observer,InstallState.ACTIVATING,0,0,"Activating rootfs");activator.activate(layout.staging,layout.current,layout.backup);
   journal.write(InstallState.READY,"installed");emit(observer,InstallState.READY,1,1,"Kali rootfs ready");return new InstallResult(layout.current,plan.manifest.sha256);
  }catch(IOException|RuntimeException e){try{journal.write(InstallState.FAILED,e.getMessage());}catch(IOException j){e.addSuppressed(j);}throw e;}
 }
 /** Installs directly from a seekable source (Android SAF descriptor); the ISO is never copied. */
 public InstallResult installSelectedIso(ByteSource iso,String expectedSha256,Consumer<InstallProgress> observer)throws IOException {
  return installSelectedIso(iso,expectedSha256,0L,observer);
 }
 /**
  * Installs directly from a seekable source with an explicit on-disk budget for the
  * extracted rootfs. Pass 0 to fall back to a conservative multiple of the compressed
  * SquashFS size (the uncompressed payload of a live image is routinely 3x its
  * compressed size, so the compressed size alone is never a safe floor).
  */
 public InstallResult installSelectedIso(ByteSource iso,String expectedSha256,long expectedRootfsBytes,Consumer<InstallProgress> observer)throws IOException {
  return installSelectedIso(iso,expectedSha256,expectedRootfsBytes,observer,null);
 }
 /** Internal fast path for an ISO whose digest was already checked by the caller. */
 InstallResult installVerifiedSelectedIso(ByteSource iso,String expectedSha256,String verifiedSha256,long expectedRootfsBytes,Consumer<InstallProgress> observer)throws IOException {
  if(verifiedSha256==null)throw new IOException("Verified ISO digest is missing");
  return installSelectedIso(iso,expectedSha256,expectedRootfsBytes,observer,verifiedSha256);
 }
 private InstallResult installSelectedIso(ByteSource iso,String expectedSha256,long expectedRootfsBytes,Consumer<InstallProgress> observer,String verifiedSha256)throws IOException {
  if(expectedSha256==null||!expectedSha256.matches("(?i)[0-9a-f]{64}"))throw new IOException("Official SHA-256 is missing or invalid");
  if(expectedRootfsBytes<0)throw new IOException("Invalid expected rootfs size");
  layout.create();
  try(OperationLock lock=OperationLock.acquire(layout.base.resolve("install.lock"))){
   checkCancelled();emit(observer,InstallState.PREFLIGHT,0,0,"Checking ARM64 device and available storage");
   if(hostArchitecture!=Architecture.ARM64)throw new IOException("Kali Live ARM64 requires an ARM64 Android device");
   if(iso.size()<2048L*32)throw new IOException("Selected file is too small to be a Kali Live ISO");
   journal.write(InstallState.VERIFYING,"official Kali Live ARM64 ISO SHA-256");
   emit(observer,InstallState.VERIFYING,verifiedSha256==null?0:iso.size(),iso.size(),verifiedSha256==null?"Verifying official SHA-256":"Using SHA-256 verified cached ISO");
   String actual=verifiedSha256;
   if(actual==null)actual=digest(iso,observer);
   if(!actual.equalsIgnoreCase(expectedSha256))throw new IOException("SHA-256 mismatch. Expected official Kali value "+expectedSha256+"; received "+actual);
   checkCancelled();
   ByteSource squashfs=new Iso9660Reader(iso).open("live/filesystem.squashfs");
   ByteBuffer superblock=squashfs.read(0,96);
   if(superblock.getInt(0)!=0x73717368)throw new IOException("ISO live/filesystem.squashfs is not a valid SquashFS image");
   long squashBytes=superblock.getLong(40);
   if(squashBytes<=0||squashBytes>squashfs.size())throw new IOException("Invalid SquashFS size in image");
   long requiredRootfs=expectedRootfsBytes>0?expectedRootfsBytes:Math.addExact(Math.multiplyExact(squashBytes,4L),1024L*1024*1024);
   long required=Math.addExact(requiredRootfs,512L*1024*1024);
   long free=layout.base.toFile().getUsableSpace();
   if(free<required)throw new IOException("Insufficient storage: need approximately "+human(required)+" free for the extracted rootfs; available "+human(free)+". Free space and try again.");
   checkCancelled();
   AtomicRootfsActivator.deleteTree(layout.staging);Files.createDirectories(layout.staging);
   journal.write(InstallState.EXTRACTING,"live/filesystem.squashfs");
   emit(observer,InstallState.EXTRACTING,0,squashBytes,"Extracting live/filesystem.squashfs directly from selected ISO");
   extractor.extract(squashfs,layout.staging,
    bytes -> emit(observer,InstallState.EXTRACTING,bytes,0,"Extracted "+human(bytes)+" of rootfs data"));
   checkCancelled();
   journal.write(InstallState.VALIDATING,"rootfs contract");emit(observer,InstallState.VALIDATING,0,0,"Validating Kali ARM64 rootfs");validator.validate(layout.staging);
   checkCancelled();
   journal.write(InstallState.ACTIVATING,"atomic switch");emit(observer,InstallState.ACTIVATING,0,0,"Activating Kali rootfs");activator.activate(layout.staging,layout.current,layout.backup);
   journal.write(InstallState.READY,"installed from selected official ISO");emit(observer,InstallState.READY,1,1,"Kali rootfs installed");return new InstallResult(layout.current,actual);
  } catch(InterruptedIOException e){try{journal.write(InstallState.CANCELLED,e.getMessage());}catch(IOException x){e.addSuppressed(x);}throw e;}
    catch(IOException|RuntimeException e){try{journal.write(InstallState.FAILED,e.getMessage());}catch(IOException x){e.addSuppressed(x);}throw e;}
 }
 private static String digest(ByteSource source,Consumer<InstallProgress> observer)throws IOException{
  try{MessageDigest md=MessageDigest.getInstance("SHA-256");byte[] b=new byte[1024*1024];long pos=0,total=source.size(),lastEmit=0;while(pos<total){checkCancelled();int n=(int)Math.min(b.length,total-pos);source.readFully(pos,b,0,n);md.update(b,0,n);pos+=n;if(observer!=null&&(pos>=total||pos-lastEmit>=64L*1024*1024)){observer.accept(new InstallProgress(InstallState.VERIFYING,pos,total,"Verifying official SHA-256"));lastEmit=pos;}}StringBuilder out=new StringBuilder(64);for(byte x:md.digest())out.append(String.format(Locale.ROOT,"%02x",x&255));return out.toString();}
  catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
 }
 private static void checkCancelled()throws InterruptedIOException{if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Installation cancelled");}
 private static String human(long n){return String.format(Locale.ROOT,"%.1f GiB",n/(1024d*1024d*1024d));}
 private static void emit(Consumer<InstallProgress> c,InstallState s,long n,long t,String d){if(c!=null)c.accept(new InstallProgress(s,n,t,d));}
}
