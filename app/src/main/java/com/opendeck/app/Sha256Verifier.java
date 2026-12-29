package com.opendeck.app;
import java.io.*;import java.nio.file.*;import java.security.*;
public final class Sha256Verifier {
 public String digest(Path file)throws IOException{
  try{MessageDigest md=MessageDigest.getInstance("SHA-256");try(InputStream in=Files.newInputStream(file)){byte[] b=new byte[131072];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}StringBuilder s=new StringBuilder();for(byte x:md.digest())s.append(String.format(java.util.Locale.ROOT,"%02x",x&255));return s.toString();}
  catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
 }
 public void verify(Path file,String expected)throws IOException{String actual=digest(file);if(!actual.equalsIgnoreCase(expected))throw new IOException("SHA-256 mismatch: "+actual);}
}