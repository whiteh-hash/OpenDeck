package com.opendeck.app;
import java.io.*;import java.nio.file.*;import java.nio.file.attribute.*;import org.apache.commons.compress.archivers.tar.*;import org.tukaani.xz.XZInputStream;
public final class SafeTarExtractor {
 private final long maxBytes;private final int maxEntries;
 public SafeTarExtractor(long bytes,int entries){if(bytes<=0||entries<=0)throw new IllegalArgumentException();maxBytes=bytes;maxEntries=entries;}
 public void extractXz(Path archive,Path destination)throws IOException{
  Path root=destination.toAbsolutePath().normalize();Files.createDirectories(root);long written=0;int count=0;
  try(InputStream raw=new BufferedInputStream(Files.newInputStream(archive));InputStream xz=new XZInputStream(raw);TarArchiveInputStream tar=new TarArchiveInputStream(xz)){
   TarArchiveEntry e;byte[] buf=new byte[65536];
   while((e=tar.getNextTarEntry())!=null){if(++count>maxEntries)throw new IOException("Archive entry limit exceeded");
    String name=e.getName();if(name==null||name.startsWith("/")||name.indexOf('\\')>=0)throw new IOException("Unsafe archive path");
    Path out=root.resolve(name).normalize();if(!out.startsWith(root)||name.contains("../")||name.equals(".."))throw new IOException("Archive path traversal");
    if(e.isSymbolicLink()){String target=e.getLinkName();Path targetPath=target.startsWith("/")?root.resolve(target.substring(1)):out.getParent().resolve(target);targetPath=targetPath.normalize();if(!targetPath.startsWith(root))throw new IOException("Symlink escapes rootfs");Files.createDirectories(out.getParent());Path relative=out.getParent().relativize(targetPath);Files.deleteIfExists(out);Files.createSymbolicLink(out,relative);continue;}
    if(e.isLink()||e.isCharacterDevice()||e.isBlockDevice()||e.isFIFO())throw new IOException("Unsupported special archive entry: "+name);
    if(e.isDirectory()){Files.createDirectories(out);continue;}if(!e.isFile())continue;
    Files.createDirectories(out.getParent());long fileBytes=0;try(OutputStream os=Files.newOutputStream(out,StandardOpenOption.CREATE_NEW)){int n;while((n=tar.read(buf))!=-1){fileBytes+=n;written+=n;if(written>maxBytes)throw new IOException("Expanded rootfs exceeds size limit");os.write(buf,0,n);}}
    if((e.getMode()&0111)!=0)out.toFile().setExecutable(true,false);
   }
  }
 }
}