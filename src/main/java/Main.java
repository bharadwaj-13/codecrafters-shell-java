import java.io.*;
import java.nio.file.*;
import java.util.*;

public class Main {
    private static final Set<String> BUILTINS =
            new HashSet<>(Arrays.asList("echo", "exit", "type", "pwd", "cd", "jobs"));
    private static int jobCount = 0;

    private static class Job {
        int id;
        Process process;
        String command;
        String status;

        Job(int id, Process process, String command, String status) {
            this.id = id;
            this.process = process;
            this.command = command;
            this.status = status;
        }
    }

    private static final List<Job> bgJobs = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            reapCompletedJobs();  // Automatic reaping before every prompt

            System.out.print("$ ");
            System.out.flush();

            if (!scanner.hasNextLine()) break;
            String input = scanner.nextLine();
            if (input.trim().isEmpty()) continue;

            if (input.contains("|")) {
                executePipeline(input);
                continue;
            }

            List<String> parts = parseArgs(input);
            if (parts.isEmpty()) continue;

            boolean isBackground = false;
            if (parts.get(parts.size() - 1).equals("&")) {
                isBackground = true;
                parts.remove(parts.size() - 1);
            }

            if (parts.isEmpty()) continue;

            String stdoutFile = null;
            String stderrFile = null;
            boolean appendStdout = false;
            boolean appendStderr = false;
            int redirectIndex = -1;

            for (int i = 0; i < parts.size(); i++) {
                String token = parts.get(i);
                if ((token.equals(">") || token.equals("1>")) && i + 1 < parts.size()) {
                    stdoutFile = parts.get(i + 1);
                    appendStdout = false;
                    redirectIndex = i;
                    break;
                } else if ((token.equals(">>") || token.equals("1>>")) && i + 1 < parts.size()) {
                    stdoutFile = parts.get(i + 1);
                    appendStdout = true;
                    redirectIndex = i;
                    break;
                } else if (token.equals("2>") && i + 1 < parts.size()) {
                    stderrFile = parts.get(i + 1);
                    appendStderr = false;
                    redirectIndex = i;
                    break;
                } else if (token.equals("2>>") && i + 1 < parts.size()) {
                    stderrFile = parts.get(i + 1);
                    appendStderr = true;
                    redirectIndex = i;
                    break;
                }
            }

            List<String> cmdArgs = (redirectIndex != -1) ? parts.subList(0, redirectIndex) : parts;
            if (cmdArgs.isEmpty()) continue;
            String command = cmdArgs.get(0);

            PrintStream originalOut = System.out;
            PrintStream originalErr = System.err;
            PrintStream outStream = originalOut;
            PrintStream errStream = originalErr;

            if (stdoutFile != null) {
                File f = new File(stdoutFile);
                if (f.getParentFile() != null) f.getParentFile().mkdirs();
                outStream = new PrintStream(new FileOutputStream(f, appendStdout));
            }
            if (stderrFile != null) {
                File f = new File(stderrFile);
                if (f.getParentFile() != null) f.getParentFile().mkdirs();
                errStream = new PrintStream(new FileOutputStream(f, appendStderr));
            }

            switch (command) {
                case "exit":
                    if (outStream != originalOut) outStream.close();
                    if (errStream != originalErr) errStream.close();
                    System.exit(cmdArgs.size() > 1 ? Integer.parseInt(cmdArgs.get(1)) : 0);
                    break;
                case "echo":
                    String[] echoArgs = cmdArgs.subList(1, cmdArgs.size()).toArray(new String[0]);
                    outStream.println(String.join(" ", echoArgs));
                    break;
                case "type":
                    handleType(cmdArgs.size() > 1 ? cmdArgs.get(1) : "", outStream);
                    break;
                case "pwd":
                    outStream.println(System.getProperty("user.dir"));
                    break;
                case "cd":
                    handleCd(cmdArgs.size() > 1 ? cmdArgs.get(1) : "", errStream);
                    break;
                case "jobs":
                    handleJobs(outStream);
                    break;
                default:
                    runExternal(cmdArgs, stdoutFile, appendStdout, stderrFile, appendStderr, isBackground);
                    break;
            }

            if (outStream != originalOut) outStream.close();
            if (errStream != originalErr) errStream.close();
        }
    }

    private static void reapCompletedJobs() {
        List<Job> doneJobs = new ArrayList<>();
        for (Job job : bgJobs) {
            if (job.status.equals("Running") && !job.process.isAlive()) {
                job.status = "Done";
                doneJobs.add(job);
            }
        }

        // Display Done jobs
        for (Job job : doneJobs) {
            int index = bgJobs.indexOf(job);
            char marker = ' ';
            if (index == bgJobs.size() - 1) marker = '+';
            else if (index == bgJobs.size() - 2) marker = '-';

            System.out.printf("[%d]%c  %-24s%s%n", job.id, marker, "Done", job.command);
        }

        // Remove them
        bgJobs.removeIf(job -> job.status.equals("Done"));
    }

    private static void handleJobs(PrintStream outStream) {
        reapCompletedJobs();  // Also reap before showing jobs

        int total = bgJobs.size();
        for (int i = 0; i < total; i++) {
            Job job = bgJobs.get(i);
            char marker = (i == total - 1) ? '+' : (i == total - 2) ? '-' : ' ';

            if (job.status.equals("Done")) {
                outStream.printf("[%d]%c  %-24s%s%n", job.id, marker, "Done", job.command);
            } else {
                outStream.printf("[%d]%c  %-24s%s &%n", job.id, marker, "Running", job.command);
            }
        }

        bgJobs.removeIf(job -> job.status.equals("Done"));
    }

    private static void handleCd(String path, PrintStream errStream) {
        if (path.isEmpty() || path.equals("~")) {
            path = System.getenv("HOME") != null ? System.getenv("HOME") : System.getProperty("user.home");
        }

        Path target;
        if (path.startsWith("/")) {
            target = Path.of(path);
        } else {
            target = Path.of(System.getProperty("user.dir")).resolve(path);
        }

        target = target.normalize();

        if (Files.isDirectory(target)) {
            System.setProperty("user.dir", target.toString());
        } else {
            errStream.println("cd: " + path + ": No such file or directory");
        }
    }

    // ==================== Pipeline & Other Methods (unchanged) ====================
    private static void executePipeline(String input) throws Exception {
        String[] pipeParts = input.split("\\s*\\|\\s*");
        List<Process> processes = new ArrayList<>();

        for (int i = 0; i < pipeParts.length; i++) {
            List<String> tokens = parseArgs(pipeParts[i].trim());
            if (tokens.isEmpty()) continue;

            String cmdName = tokens.get(0);
            List<String> cmdArgs = tokens.subList(1, tokens.size());

            if (BUILTINS.contains(cmdName)) {
                String output = executeBuiltinInPipeline(cmdName, cmdArgs);
                if (i == pipeParts.length - 1) {
                    System.out.print(output);
                } else {
                    ProcessBuilder pb = new ProcessBuilder("cat");
                    Process catProc = pb.start();
                    try (PrintWriter pw = new PrintWriter(catProc.getOutputStream(), true)) {
                        pw.print(output);
                    }
                    processes.add(catProc);
                }
                continue;
            }

            String execPath = findInPath(cmdName);
            if (execPath == null) {
                System.out.println(cmdName + ": command not found");
                return;
            }

            ProcessBuilder pb = new ProcessBuilder();
            List<String> fullCmd = new ArrayList<>();
            fullCmd.add(execPath);
            fullCmd.addAll(cmdArgs);
            pb.command(fullCmd);
            pb.directory(new File(System.getProperty("user.dir")));
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);

            if (i < pipeParts.length - 1) {
                pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
            } else {
                pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
            }

            Process proc = pb.start();
            processes.add(proc);
        }

        for (int i = 0; i < processes.size() - 1; i++) {
            Process from = processes.get(i);
            Process to = processes.get(i + 1);
            new Thread(() -> {
                try {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = from.getInputStream().read(buf)) > 0) {
                        to.getOutputStream().write(buf, 0, len);
                        to.getOutputStream().flush();
                    }
                    to.getOutputStream().close();
                } catch (IOException ignored) {}
            }).start();
        }

        for (Process p : processes) {
            try {
                p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception ignored) {}
        }
    }

    private static String executeBuiltinInPipeline(String cmd, List<String> args) {
        if (cmd.equals("echo")) return String.join(" ", args) + "\n";
        if (cmd.equals("pwd")) return System.getProperty("user.dir") + "\n";
        if (cmd.equals("type")) {
            String arg = args.isEmpty() ? "" : args.get(0);
            if (BUILTINS.contains(arg)) return arg + " is a shell builtin\n";
            String found = findInPath(arg);
            return (found != null ? arg + " is " + found : arg + ": not found") + "\n";
        }
        return "";
    }

    private static List<String> parseArgs(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuote = false, inDoubleQuote = false, escaped = false, hasToken = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (inSingleQuote) {
                if (c == '\'') inSingleQuote = false;
                else current.append(c);
            } else if (escaped) {
                current.append(c);
                hasToken = true;
                escaped = false;
            } else if (inDoubleQuote) {
                if (c == '\\' && i + 1 < input.length() && 
                    (input.charAt(i + 1) == '"' || input.charAt(i + 1) == '\\')) {
                    current.append(input.charAt(++i));
                } else if (c == '"') {
                    inDoubleQuote = false;
                } else {
                    current.append(c);
                }
            } else {
                if (c == '\\') {
                    escaped = true;
                    hasToken = true;
                } else if (c == '\'') {
                    inSingleQuote = true;
                    hasToken = true;
                } else if (c == '"') {
                    inDoubleQuote = true;
                    hasToken = true;
                } else if (c == ' ' || c == '\t') {
                    if (hasToken || current.length() > 0) {
                        args.add(current.toString());
                        current.setLength(0);
                        hasToken = false;
                    }
                } else {
                    current.append(c);
                    hasToken = true;
                }
            }
        }
        if (hasToken || current.length() > 0) args.add(current.toString());
        return args;
    }

    private static void handleType(String cmd, PrintStream outStream) {
        if (cmd.isEmpty()) return;
        if (BUILTINS.contains(cmd)) {
            outStream.println(cmd + " is a shell builtin");
            return;
        }
        String found = findInPath(cmd);
        outStream.println(found != null ? cmd + " is " + found : cmd + ": not found");
    }

    private static void runExternal(
            List<String> parts,
            String stdoutFile,
            boolean appendStdout,
            String stderrFile,
            boolean appendStderr,
            boolean isBackground)
            throws IOException, InterruptedException {
        String execPath = findInPath(parts.get(0));
        if (execPath == null) {
            System.out.println(parts.get(0) + ": command not found");
            return;
        }
        List<String> cmd = new ArrayList<>(Arrays.asList("/bin/bash", "-c", 
                "exec -a \"$1\" \"$2\" \"${@:3}\"", "_", parts.get(0), execPath));
        for (int i = 1; i < parts.size(); i++) cmd.add(parts.get(i));

        ProcessBuilder pb = new ProcessBuilder(cmd);
        if (stdoutFile != null) {
            File f = new File(stdoutFile);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            pb.redirectOutput(appendStdout ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
        } else pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);

        if (stderrFile != null) {
            File f = new File(stderrFile);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            pb.redirectError(appendStderr ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
        } else pb.redirectError(ProcessBuilder.Redirect.INHERIT);

        Process process = pb.start();
        if (isBackground) {
            jobCount++;
            System.out.println("[" + jobCount + "] " + process.pid());

            String fullCmd = String.join(" ", parts);
            bgJobs.add(new Job(jobCount, process, fullCmd, "Running"));
        } else {
            process.waitFor();
        }
    }

    private static String findInPath(String cmd) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isEmpty()) return null;
        for (String dir : pathEnv.split(File.pathSeparator)) {
            File file = new File(dir, cmd);
            if (file.isFile() && file.canExecute()) return file.getAbsolutePath();
        }
        return null;
    }
}