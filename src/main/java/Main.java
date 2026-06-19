import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class Main {

    static Path cwd = Path.of(System.getProperty("user.dir"));
    static Map<Integer, Process> jobs = new LinkedHashMap<>();
    static Map<Integer, String> jobCmds = new LinkedHashMap<>();
    static int nextJobId = 1;

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        while (true) {
            System.out.print("$ ");
            System.out.flush();
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) continue;

            if (input.contains("|")) {
                executePipeline(input);
                continue;
            }

            // ... (your existing single command code remains the same)
            List<String> tokens = tokenize(input);
            if (tokens.isEmpty()) continue;

            boolean isBackground = false;
            if (tokens.get(tokens.size() - 1).equals("&")) {
                isBackground = true;
                tokens.remove(tokens.size() - 1);
            }

            List<String> cmd = new ArrayList<>();
            String stdoutFile = null, stderrFile = null;
            boolean appendOut = false, appendErr = false;

            for (int i = 0; i < tokens.size(); i++) {
                String t = tokens.get(i);
                if ((t.equals(">") || t.equals("1>")) && i + 1 < tokens.size()) {
                    stdoutFile = tokens.get(++i);
                    appendOut = false;
                } else if (t.equals("2>") && i + 1 < tokens.size()) {
                    stderrFile = tokens.get(++i);
                    appendErr = false;
                } else if ((t.equals(">>") || t.equals("1>>")) && i + 1 < tokens.size()) {
                    stdoutFile = tokens.get(++i);
                    appendOut = true;
                } else if (t.equals("2>>") && i + 1 < tokens.size()) {
                    stderrFile = tokens.get(++i);
                    appendErr = true;
                } else {
                    cmd.add(t);
                }
            }

            if (cmd.isEmpty()) continue;

            String command = cmd.get(0);
            String arg = cmd.size() > 1 ? cmd.get(1) : "";

            if (isBackground) {
                startBackground(cmd);
                continue;
            }

            PrintStream origOut = System.out;
            PrintStream origErr = System.err;
            if (stdoutFile != null) {
                File f = new File(stdoutFile);
                f.getParentFile().mkdirs();
                System.setOut(new PrintStream(new FileOutputStream(f, appendOut)));
            }
            if (stderrFile != null) {
                File f = new File(stderrFile);
                f.getParentFile().mkdirs();
                System.setErr(new PrintStream(new FileOutputStream(f, appendErr)));
            }

            switch (command) {
                case "exit":
                    System.exit(arg.isEmpty() ? 0 : Integer.parseInt(arg));
                    break;
                case "echo":
                    System.out.println(String.join(" ", cmd.subList(1, cmd.size())));
                    break;
                case "type":
                    handleType(arg);
                    break;
                case "pwd":
                    System.out.println(cwd.toString());
                    break;
                case "cd":
                    handleCd(arg);
                    break;
                case "jobs":
                    handleJobs();
                    break;
                default:
                    runExternal(cmd, stdoutFile, stderrFile, appendOut, appendErr);
            }

            System.setOut(origOut);
            System.setErr(origErr);
        }
    }

    private static void executePipeline(String input) throws Exception {
        String[] parts = input.split("\\s*\\|\\s*");
        List<Process> processes = new ArrayList<>();

        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            List<String> tokens = tokenize(part);
            if (tokens.isEmpty()) continue;

            String cmdName = tokens.get(0);
            List<String> cmdArgs = tokens.subList(1, tokens.size());

            if (Set.of("echo", "type", "pwd").contains(cmdName)) {
                String output = executeBuiltinInPipe(cmdName, cmdArgs);
                if (i == parts.length - 1) {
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
            pb.directory(cwd.toFile());
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);

            if (i < parts.length - 1) {
                pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
            } else {
                pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
            }

            Process proc = pb.start();
            processes.add(proc);
        }

        // Pipe data from one process to the next
        for (int i = 0; i < processes.size() - 1; i++) {
            Process src = processes.get(i);
            Process dest = processes.get(i + 1);

            new Thread(() -> {
                try (InputStream is = src.getInputStream();
                     OutputStream os = dest.getOutputStream()) {
                    is.transferTo(os);
                    os.close();
                } catch (IOException ignored) {}
            }).start();
        }

        // For cases like tail -f | head, we don't wait forever
        // We wait a reasonable time or just let head finish
        for (Process p : processes) {
            try {
                p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {}
        }
    }

    private static String executeBuiltinInPipe(String cmd, List<String> args) {
        if (cmd.equals("echo")) return String.join(" ", args) + "\n";
        if (cmd.equals("pwd")) return cwd.toString() + "\n";
        if (cmd.equals("type")) {
            String arg = args.isEmpty() ? "" : args.get(0);
            Set<String> builtins = Set.of("exit", "echo", "type", "pwd", "cd", "jobs");
            if (builtins.contains(arg)) {
                return arg + " is a shell builtin\n";
            } else {
                String path = findInPath(arg);
                return (path != null ? arg + " is " + path : arg + ": not found") + "\n";
            }
        }
        return "";
    }

    // ==================== Your original methods (keep them as-is) ====================
    static int allocateJobId() {
        for (int i = 1; i < nextJobId; i++) {
            if (!jobs.containsKey(i)) return i;
        }
        return nextJobId++;
    }

    static void startBackground(List<String> cmd) throws Exception {
        String path = findInPath(cmd.get(0));
        if (path == null) {
            System.out.println(cmd.get(0) + ": command not found");
            return;
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(cwd.toFile());
        pb.inheritIO();
        Process p = pb.start();
        int jid = allocateJobId();
        jobs.put(jid, p);
        jobCmds.put(jid, String.join(" ", cmd));
        System.out.println("[" + jid + "] " + p.pid());
    }

    static void handleJobs() {
        List<Integer> keys = new ArrayList<>(jobs.keySet());
        int size = keys.size();
        List<Integer> toRemove = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            int jid = keys.get(i);
            Process p = jobs.get(jid);
            boolean alive = p.isAlive();

            char marker = (i == size - 1) ? '+' : (i == size - 2) ? '-' : ' ';

            String statusPadded = alive ? String.format("%-24s", "Running") : String.format("%-24s", "Done");
            String suffix = alive ? " &" : "";

            System.out.println("[" + jid + "]" + marker + "  " + statusPadded + jobCmds.get(jid) + suffix);

            if (!alive) toRemove.add(jid);
        }

        for (int jid : toRemove) {
            jobs.remove(jid);
            jobCmds.remove(jid);
        }
    }

    static List<String> tokenize(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int i = 0;
        while (i < input.length()) {
            char c = input.charAt(i);
            if (c == '\'') {
                i++;
                while (i < input.length() && input.charAt(i) != '\'') cur.append(input.charAt(i++));
                i++;
            } else if (c == '"') {
                i++;
                while (i < input.length() && input.charAt(i) != '"') {
                    if (input.charAt(i) == '\\' && i + 1 < input.length()) {
                        char next = input.charAt(i + 1);
                        if ("\"\\$`".indexOf(next) >= 0) {
                            cur.append(next);
                            i += 2;
                        } else {
                            cur.append('\\'); cur.append(next); i += 2;
                        }
                    } else {
                        cur.append(input.charAt(i++));
                    }
                }
                i++;
            } else if (c == '\\') {
                if (i + 1 < input.length()) {
                    cur.append(input.charAt(i + 1));
                    i += 2;
                } else i++;
            } else if (c == ' ' || c == '\t') {
                if (cur.length() > 0) {
                    tokens.add(cur.toString());
                    cur.setLength(0);
                }
                i++;
            } else {
                cur.append(c);
                i++;
            }
        }
        if (cur.length() > 0) tokens.add(cur.toString());
        return tokens;
    }

    static void handleCd(String arg) {
        Path target;
        if (arg.equals("~") || arg.isEmpty()) {
            target = Path.of(System.getenv("HOME") != null ? System.getenv("HOME") : System.getProperty("user.home"));
        } else if (arg.startsWith("/")) {
            target = Path.of(arg);
        } else {
            target = cwd.resolve(arg);
        }
        target = target.normalize();
        if (Files.isDirectory(target)) {
            cwd = target;
        } else {
            System.out.println("cd: " + arg + ": No such file or directory");
        }
    }

    static void handleType(String cmd) {
        if (Set.of("exit", "echo", "type", "pwd", "cd", "jobs").contains(cmd)) {
            System.out.println(cmd + " is a shell builtin");
        } else {
            String path = findInPath(cmd);
            if (path != null) System.out.println(cmd + " is " + path);
            else System.out.println(cmd + ": not found");
        }
    }

    static String findInPath(String cmd) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) return null;
        for (String dir : pathEnv.split(File.pathSeparator)) {
            File f = new File(dir, cmd);
            if (f.exists() && f.canExecute()) return f.getAbsolutePath();
        }
        return null;
    }

    static void runExternal(List<String> tokens, String stdoutFile, String stderrFile, boolean appendOut, boolean appendErr) throws Exception {
        String path = findInPath(tokens.get(0));
        if (path == null) {
            System.err.println(tokens.get(0) + ": command not found");
            return;
        }
        ProcessBuilder pb = new ProcessBuilder(tokens);
        pb.directory(cwd.toFile());

        if (stdoutFile != null) {
            File f = new File(stdoutFile);
            f.getParentFile().mkdirs();
            pb.redirectOutput(appendOut ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
        } else {
            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        }

        if (stderrFile != null) {
            File f = new File(stderrFile);
            f.getParentFile().mkdirs();
            pb.redirectError(appendErr ? ProcessBuilder.Redirect.appendTo(f) : ProcessBuilder.Redirect.to(f));
        } else {
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
        }

        pb.start().waitFor();
    }
}