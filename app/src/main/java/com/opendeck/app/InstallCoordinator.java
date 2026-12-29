package com.opendeck.app;
import java.io.IOException;import java.nio.file.*;import java.nio.channels.FileChannel;import java.util.function.Consumer;
public final class InstallCoordinator {
 private final RootfsLayout layout;private final ArtifactSource downloader;private final Architecture hostArchitecture;private final Sha256Verifier verifier;private final SquashFsExtractor extractor;private final RootfsValidator validator;private final AtomicRootfsActivator activator;private final InstallJournal journal;
 public InstallCoordinator(RootfsLayout l){this(l,new ArtifactDownloader(),Architecture.detect());}
 public InstallCoordinator(RootfsLayout l,ArtifactSource source,Architecture architecture){layout=l;downloader=source;hostArchitecture=architecture;verifier=new Sha256Verifier();extractor=new SquashFsExtractor(16L*1024*1024*1024,500000);validator=new RootfsValidator();activator=new AtomicRootfsActivator();journal=new InstallJournal(l.journal);}
 public InstallResult install(InstallPlan plan,Consumer<InstallProgress> observer)throws IOException{
  layout.create();try(OperationLock lock=OperationLock.acquire(layout.base.resolve("install.lock"))){
   emit(observer,InstallState.PREFLIGHT,0,0,"Checking device and storage");if(hostArchitecture!=Architecture.ARM64)throw new IOException("Kali ARM64 requires an ARM64 Android device");
   journal.write(InstallState.PREFLIGHT,"preflight");Path archive=layout.downloads.resolve("kali-live-arm64.iso");
   emit(observer,InstallState.DOWNLOADING,0,plan.manifest.expectedBytes,"Downloading rootfs");
   downloader.download(plan.manifest,archive,(n,t)->emit(observer,InstallState.DOWNLOADING,n,t,"Downloading rootfs"));
   journal.write(InstallState.VERIFYING,"sha256");emit(observer,InstallState.VERIFYING,0,0,"Verifying SHA-256");verifier.verify(archive,plan.manifest.sha256);
   AtomicRootfsActivator.deleteTree(layout.staging);Files.createDirectories(layout.staging);journal.write(InstallState.EXTRACTING,"ISO9660/live/filesystem.squashfs");
   emit(observer,InstallState.EXTRACTING,0,0,"Reading live/filesystem.squashfs from Kali Live ISO");
   try(FileChannel channel=FileChannel.open(archive,StandardOpenOption.READ)){
    ByteSource iso=ByteSource.of(channel);
    ByteSource squashfs=new Iso9660Reader(iso).open("live/filesystem.squashfs");
    extractor.extract(squashfs,layout.staging);
   }
   journal.write(InstallState.VALIDATING,"rootfs contract");emit(observer,InstallState.VALIDATING,0,0,"Validating Kali ARM64 rootfs");validator.validate(layout.staging);
   journal.write(InstallState.ACTIVATING,"atomic switch");emit(observer,InstallState.ACTIVATING,0,0,"Activating rootfs");activator.activate(layout.staging,layout.current,layout.backup);
   journal.write(InstallState.READY,"installed");emit(observer,InstallState.READY,1,1,"Kali rootfs ready");return new InstallResult(layout.current,plan.manifest.sha256);
  }catch(IOException|RuntimeException e){try{journal.write(InstallState.FAILED,e.getMessage());}catch(IOException j){e.addSuppressed(j);}throw e;}
 }
 private static void emit(Consumer<InstallProgress> c,InstallState s,long n,long t,String d){if(c!=null)c.accept(new InstallProgress(s,n,t,d));}
}