package com.example.minioj.judge;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class DockerCommandBuilder {

    private DockerCommandBuilder() {
    }

    public static int heapLimitMb(int memoryLimitMb) {
        return Math.max(64, (int) Math.floor(memoryLimitMb * 0.6));
    }

    public static List<String> compileArgs(String containerName, Path attemptDir, Language language) {
        List<String> args = new ArrayList<>();
        args.add("run");
        args.add("--rm");
        args.add("--name");
        args.add(containerName);
        args.add("--network");
        args.add("none");
        args.add("--memory");
        args.add("512m");
        args.add("--cpus");
        args.add("1");
        args.add("--pids-limit");
        args.add("64");
        addIsolation(args);
        args.add("-v");
        args.add(hostDir(attemptDir) + ":/workspace:rw");
        args.add("-w");
        args.add("/workspace");
        args.add(language.image());
        if (language == Language.JAVA) {
            args.add("javac");
            args.add("-encoding");
            args.add("UTF-8");
            args.add("Main.java");
        } else {
            args.add("python3");
            args.add("-c");
            args.add("compile(open('main.py', encoding='utf-8').read(), 'main.py', 'exec')");
        }
        return args;
    }

    public static List<String> runArgs(String containerName, Path attemptDir, Language language, int memoryLimitMb) {
        List<String> args = new ArrayList<>();
        args.add("run");
        args.add("--name");
        args.add(containerName);
        args.add("-i");
        args.add("--network");
        args.add("none");
        args.add("--memory");
        args.add(memoryLimitMb + "m");
        args.add("--memory-swap");
        args.add(memoryLimitMb + "m");
        args.add("--cpus");
        args.add("1");
        args.add("--pids-limit");
        args.add("64");
        addIsolation(args);
        args.add("-v");
        args.add(hostDir(attemptDir) + ":/workspace:ro");
        args.add("-w");
        args.add("/workspace");
        args.add(language.image());
        if (language == Language.JAVA) {
            args.add("java");
            args.add("-Xmx" + heapLimitMb(memoryLimitMb) + "M");
            args.add("-XX:-UsePerfData");
            args.add("-cp");
            args.add("/workspace");
            args.add("Main");
        } else {
            args.add("python3");
            args.add("-B");
            args.add("main.py");
        }
        return args;
    }

    private static void addIsolation(List<String> args) {
        args.add("--pull");
        args.add("never");
        args.add("--user");
        args.add("65534:65534");
        args.add("--ulimit");
        args.add("nofile=256:256");
        args.add("--read-only");
        args.add("--tmpfs");
        args.add("/tmp:rw,noexec,nosuid,size=64m,mode=1777");
        args.add("--cap-drop");
        args.add("ALL");
        args.add("--security-opt");
        args.add("no-new-privileges");
    }

    private static String hostDir(Path attemptDir) {
        return attemptDir.toAbsolutePath().normalize().toString().replace('\\', '/');
    }
}
