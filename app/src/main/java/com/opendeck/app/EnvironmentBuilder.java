package com.opendeck.app;
import java.util.*;
public final class EnvironmentBuilder {public Map<String,String> build(){Map<String,String>e=new LinkedHashMap<>();e.put("HOME","/root");e.put("LANG","C.UTF-8");e.put("PATH","/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");e.put("TERM","xterm-256color");e.put("TMPDIR","/tmp");return Collections.unmodifiableMap(e);}}