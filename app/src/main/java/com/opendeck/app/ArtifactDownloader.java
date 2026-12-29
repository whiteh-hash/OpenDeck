package com.opendeck.app;
import java.io.*;import java.net.*;import java.nio.file.*;
public final class ArtifactDownloader implements ArtifactSource {
 @Override public Path download(RootfsManifest manifest,Path destination,DownloadObserver observer)throws IOException{
  Files.createDirectories(destination.toAbsolutePath().getParent());Path part=destination.resolveSibling(destination.getFileName()+".part");
  long offset=Files.exists(part)?Files.size(part):0;HttpURLConnection c=(HttpURLConnection)manifest.uri.toURL().openConnection();
  c.setConnectTimeout(20000);c.setReadTimeout(30000);c.setInstanceFollowRedirects(false);
  if(offset>0)c.setRequestProperty("Range","bytes="+offset+"-");
  int code=c.getResponseCode();
  if(code==301||code==302||code==307||code==308)throw new IOException("Redirects are not accepted for rootfs artifacts");
  if(offset>0&&code!=206){Files.deleteIfExists(part);offset=0;}
  if(code!=(offset>0?206:200))throw new IOException("HTTP download failed: "+code);
  long declared=c.getContentLengthLong();long total=declared>0?declared+offset:manifest.expectedBytes;
  try(InputStream in=new BufferedInputStream(c.getInputStream());OutputStream out=new BufferedOutputStream(Files.newOutputStream(part,StandardOpenOption.CREATE,offset>0?StandardOpenOption.APPEND:StandardOpenOption.TRUNCATE_EXISTING))){
   byte[] buf=new byte[128*1024];long n=offset;int read;
   while((read=in.read(buf))!=-1){n+=read;if(manifest.expectedBytes>0&&n>manifest.expectedBytes)throw new IOException("Artifact exceeds declared size");out.write(buf,0,read);if(observer!=null)observer.onProgress(n,total);}
  }finally{c.disconnect();}
  if(manifest.expectedBytes>0&&Files.size(part)!=manifest.expectedBytes)throw new IOException("Artifact size mismatch");
  Files.move(part,destination,StandardCopyOption.REPLACE_EXISTING);return destination;
 }
}