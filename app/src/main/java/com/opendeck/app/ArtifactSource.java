package com.opendeck.app;
import java.io.IOException;import java.nio.file.Path;
public interface ArtifactSource {Path download(RootfsManifest manifest,Path destination,DownloadObserver observer)throws IOException;}