package com.opendeck.app;
import java.util.Objects;
public final class InstallPlan {public final RootfsManifest manifest;public InstallPlan(RootfsManifest m){manifest=Objects.requireNonNull(m);}}