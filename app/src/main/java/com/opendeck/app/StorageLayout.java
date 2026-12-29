package com.opendeck.app;
import java.nio.file.Path;
public final class StorageLayout {private final Path files;public StorageLayout(Path p){files=p;}public RootfsLayout rootfs(){return new RootfsLayout(files);}public Path logs(){return files.resolve("logs");}}