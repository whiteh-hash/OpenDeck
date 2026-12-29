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
 private final RootfsLayout layout; private final SquashFsExtractor extractor; private final RootfsValidator validator;
 private final AtomicRootfsActivator activator; private final InstallJournal journal;
 public InstallCoordinator(RootfsLayout l){layout=l;extractor=new SquashFsExtractor(16L*1024*1024*1024,500000);validator=new RootfsValidator();activator=new AtomicRootfsActivator();journal=new InstallJournal(l.journal);}

 /** Installs directly from a seekable source (Android SAF descriptor); the ISO is never copied. */
 public InstallResult installSelectedIso(ByteSource iso,String expectedSha256,Consumer<InstallProgress> observer)throws IOException {
  if(expectedSha256==null||!expectedSha256.matches("(?i)[0-9a-f]{64}"))throw new IOException("Official SHA-256 is missing or invalid");
  layout.create();
  try(OperationLock lock=OperationLock.acquire(layout.base.resolve("install.lock"))){
   checkCancelled();emit(observer,InstallState.PREFLIGHT,0,0,"Checking ARM64 device and available storage");
   if(Architecture.detect()!=Architecture.ARM64)throw new IOException("Kali Live ARM64 requires an ARM64 Android device");
   if(iso.size()<2048L*32)throw new IOException("Selected file is too small to be a Kali Live ISO");
   journal.write(InstallState.VERIFYING,"official Kali Live ARM64 ISO SHA-256");
   emit(observer,InstallState.VERIFYING,0,iso.size(),"Verifying official SHA-256");
   String actual=digest(iso,observer);
   if(!actual.equalsIgnoreCase(expectedSha256))throw new IOException("SHA-256 mismatch. Expected official Kali value "+expectedSha256+"; received "+actual);
   checkCancelled();
   ByteBuffer superblock=iso.read(0,96);
   if(superblock.getInt(0)!=0x73717368)throw new IOException("ISO does not contain a valid SquashFS superblock at the selected payload");
   long squashBytes=superblock.getLong(40);
   if(squashBytes<=0||squashBytes>iso.size())throw new IOException("Invalid SquashFS size in image");
   long required=Math.max(8L*1024*1024*1024,Math.addExact(Math.multiplyExact(squashBytes,2L),1024L*1024*1024));
   long free=Files.getFileStore(layout.base).getUsableSpace();
   if(free<required)throw new IOException("Insufficient storage: need approximately "+human(required)+" free; available "+human(free)+". Free space and try again.");
   checkCancelled();
   AtomicRootfsActivator.deleteTree(layout.staging);Files.createDirectories(layout.staging);
   journal.write(InstallState.EXTRACTING,"live/filesystem.squashfs");
   emit(observer,InstallState.EXTRACTING,0,squashBytes,"Extracting live/filesystem.squashfs directly from selected ISO");
   extractor.extract(new Iso9660Reader(iso).open("live/filesystem.squashfs"),layout.staging);
   checkCancelled();
   journal.write(InstallState.VALIDATING,"rootfs contract");emit(observer,InstallState.VALIDATING,0,0,"Validating Kali ARM64 rootfs");validator.validate(layout.staging);
   checkCancelled();
   journal.write(InstallState.ACTIVATING,"atomic switch");emit(observer,InstallState.ACTIVATING,0,0,"Activating Kali rootfs");activator.activate(layout.staging,layout.current,layout.backup);
   journal.write(InstallState.READY,"installed from selected official ISO");emit(observer,InstallState.READY,1,1,"Kali rootfs installed");return new InstallResult(layout.current,actual);
  } catch(InterruptedIOException e){try{journal.write(InstallState.CANCELLED,e.getMessage());}catch(IOException x){e.addSuppressed(x);}throw e;}
    catch(IOException|RuntimeException e){try{journal.write(InstallState.FAILED,e.getMessage());}catch(IOException x){e.addSuppressed(x);}throw e;}
 }
 private static String digest(ByteSource source,Consumer<InstallProgress> observer)throws IOException{
  try{MessageDigest md=MessageDigest.getInstance("SHA-256");byte[] b=new byte[1024*1024];long pos=0,total=source.size();while(pos<total){checkCancelled();int n=(int)Math.min(b.length,total-pos);source.readFully(pos,b,0,n);md.update(b,0,n);pos+=n;if(observer!=null)observer.accept(new InstallProgress(InstallState.VERIFYING,pos,total,"Verifying official SHA-256"));}StringBuilder out=new StringBuilder(64);for(byte x:md.digest())out.append(String.format(Locale.ROOT,"%02x",x&255));return out.toString();}
  catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
 }
 private static void checkCancelled()throws InterruptedIOException{if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Installation cancelled");}
 private static String human(long n){return String.format(Locale.ROOT,"%.1f GiB",n/(1024d*1024d*1024d));}
 private static void emit(Consumer<InstallProgress> c,InstallState s,long n,long t,String d){if(c!=null)c.accept(new InstallProgress(s,n,t,d));}
}
