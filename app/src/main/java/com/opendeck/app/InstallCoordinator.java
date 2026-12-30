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
   emit(observer,InstallState.DOWNLOADING,0,plan.manifest.expectedBytes,"Downloading rootfs");
   downloader.download(plan.manifest,archive,(n,t)->emit(observer,InstallState.DOWNLOADING,n,t,"Downloading rootfs"));
   journal.write(InstallState.VERIFYING,"sha256");emit(observer,InstallState.VERIFYING,0,0,"Verifying SHA-256");verifier.verify(archive,plan.manifest.sha256);
   AtomicRootfsActivator.deleteTree(layout.staging);Files.createDirectories(layout.staging);journal.write(InstallState.EXTRACTING,"ISO9660/live/filesystem.squashfs");
   emit(observer,InstallState.EXTRACTING,0,0,"Leyendo live/filesystem.squashfs del ISO Live de Kali");
   try(java.nio.channels.FileChannel channel=java.nio.channels.FileChannel.open(archive,StandardOpenOption.READ)){
    extractor.extract(new Iso9660Reader(ByteSource.of(channel)).open("live/filesystem.squashfs"),layout.staging);
   }
   journal.write(InstallState.VALIDATING,"rootfs contract");emit(observer,InstallState.VALIDATING,0,0,"Validando el rootfs Kali ARM64");validator.validate(layout.staging);
   journal.write(InstallState.ACTIVATING,"atomic switch");emit(observer,InstallState.ACTIVATING,0,0,"Activating rootfs");activator.activate(layout.staging,layout.current,layout.backup);
   journal.write(InstallState.READY,"installed");emit(observer,InstallState.READY,1,1,"Kali rootfs ready");return new InstallResult(layout.current,plan.manifest.sha256);
  }catch(IOException|RuntimeException e){try{journal.write(InstallState.FAILED,e.getMessage());}catch(IOException j){e.addSuppressed(j);}throw e;}
 }
 /** Installs directly from a seekable source (Android SAF descriptor); the ISO is never copied. */
 public InstallResult installSelectedIso(ByteSource iso,String expectedSha256,Consumer<InstallProgress> observer)throws IOException {
  if(expectedSha256==null||!expectedSha256.matches("(?i)[0-9a-f]{64}"))throw new IOException("Official SHA-256 is missing or invalid");
  layout.create();
  try(OperationLock lock=OperationLock.acquire(layout.base.resolve("install.lock"))){
   checkCancelled();emit(observer,InstallState.PREFLIGHT,0,0,"Comprobando dispositivo ARM64 y espacio disponible");
   if(hostArchitecture!=Architecture.ARM64)throw new IOException("Kali Live ARM64 requires an ARM64 Android device");
   if(iso.size()<2048L*32)throw new IOException("El archivo seleccionado es demasiado pequeño para ser un ISO Live de Kali");
   journal.write(InstallState.VERIFYING,"official Kali Live ARM64 ISO SHA-256");
   emit(observer,InstallState.VERIFYING,0,iso.size(),"Verificando el SHA-256 oficial");
   String actual=digest(iso,observer);
   if(!actual.equalsIgnoreCase(expectedSha256))throw new IOException("SHA-256 no coincide. Valor oficial de Kali esperado "+expectedSha256+"; received "+actual);
   checkCancelled();
   ByteSource squashfs=new Iso9660Reader(iso).open("live/filesystem.squashfs");
   ByteBuffer superblock=squashfs.read(0,96);
   if(superblock.getInt(0)!=0x73717368)throw new IOException("El live/filesystem.squashfs del ISO no es una imagen SquashFS válida");
   long squashBytes=superblock.getLong(40);
   if(squashBytes<=0||squashBytes>squashfs.size())throw new IOException("Invalid SquashFS size in image");
   long required=Math.max(1L*1024*1024*1024,Math.addExact(Math.multiplyExact(squashBytes,2L),1024L*1024*1024));
   long free=layout.base.toFile().getUsableSpace();
   if(free<required)throw new IOException("Espacio insuficiente: se necesitan aprox. "+human(required)+" libres; hay "+human(free)+". Libera espacio e inténtalo de nuevo.");
   checkCancelled();
   AtomicRootfsActivator.deleteTree(layout.staging);Files.createDirectories(layout.staging);
   journal.write(InstallState.EXTRACTING,"live/filesystem.squashfs");
   // Metadata-only inventory: the exact uncompressed size and entry count. The
   // squashfs expands ~2.4x (gzip), so the ISO size says nothing about the rootfs.
   SquashFsInventory.Result inventory=SquashFsInventory.inventory(squashfs);
   journal.write(InstallState.EXTRACTING,"rootfs "+inventory.human()+" en "+inventory.entries+" entradas");
   checkCancelled();
   emit(observer,InstallState.EXTRACTING,0,inventory.bytes,"Rootfs descomprimido: "+inventory.human()+" ("+inventory.entries+" archivos)");
   // Free space must cover the real expanded tree plus a margin, not the ISO size.
   long requiredExtraction=inventory.bytes+512L*1024*1024;
   long freeExtraction=layout.base.toFile().getUsableSpace();
   if(freeExtraction<requiredExtraction)throw new IOException("Espacio insuficiente para extraer: se necesitan "+human(requiredExtraction)+" libres (el rootfs descomprimido pesa "+inventory.human()+"); hay "+human(freeExtraction)+".");
   extractor.extract(squashfs,layout.staging,
    bytes -> emit(observer,InstallState.EXTRACTING,bytes,inventory.bytes,"Extraídos "+human(bytes)+" de "+inventory.human()));
   checkCancelled();
   journal.write(InstallState.VALIDATING,"rootfs contract");emit(observer,InstallState.VALIDATING,0,0,"Validando el rootfs Kali ARM64");validator.validate(layout.staging);
   checkCancelled();
   journal.write(InstallState.ACTIVATING,"atomic switch");emit(observer,InstallState.ACTIVATING,0,0,"Activando el rootfs de Kali");activator.activate(layout.staging,layout.current,layout.backup);
   journal.write(InstallState.READY,"installed from selected official ISO");emit(observer,InstallState.READY,1,1,"Rootfs de Kali instalado");return new InstallResult(layout.current,actual);
  } catch(InterruptedIOException e){try{journal.write(InstallState.CANCELLED,e.getMessage());}catch(IOException x){e.addSuppressed(x);}throw e;}
    catch(IOException|RuntimeException e){try{journal.write(InstallState.FAILED,e.getMessage());}catch(IOException x){e.addSuppressed(x);}throw e;}
 }
 private static String digest(ByteSource source,Consumer<InstallProgress> observer)throws IOException{
  try{MessageDigest md=MessageDigest.getInstance("SHA-256");byte[] b=new byte[1024*1024];long pos=0,total=source.size();while(pos<total){checkCancelled();int n=(int)Math.min(b.length,total-pos);source.readFully(pos,b,0,n);md.update(b,0,n);pos+=n;if(observer!=null)observer.accept(new InstallProgress(InstallState.VERIFYING,pos,total,"Verificando el SHA-256 oficial"));}StringBuilder out=new StringBuilder(64);for(byte x:md.digest())out.append(String.format(Locale.ROOT,"%02x",x&255));return out.toString();}
  catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
 }
 private static void checkCancelled()throws InterruptedIOException{if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Installation cancelled");}
 private static String human(long n){return String.format(Locale.ROOT,"%.1f GiB",n/(1024d*1024d*1024d));}
 private static void emit(Consumer<InstallProgress> c,InstallState s,long n,long t,String d){if(c!=null)c.accept(new InstallProgress(s,n,t,d));}
}
