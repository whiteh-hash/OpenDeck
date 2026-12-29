package com.opendeck.app;
public interface DownloadObserver { void onProgress(long received,long total); }