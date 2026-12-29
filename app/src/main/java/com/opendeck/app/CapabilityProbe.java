package com.opendeck.app;
import java.nio.file.*;
public final class CapabilityProbe {public boolean supportsArm64(){return Architecture.detect()==Architecture.ARM64;}public boolean hasRootfs(Path p){return Files.isDirectory(p)&&Files.isRegularFile(p.resolve("bin/sh"));}public boolean hasProot(Path p){return Files.isRegularFile(p)&&Files.isExecutable(p);}}