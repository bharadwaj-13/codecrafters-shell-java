import java.io.File;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.Set;

public class Main {

    static Path cwd = Path.of(System.getProperty("user.dir"));
    static Map<Integer, Process> jobs = new LinkedHashMap<>();
    static Map<Integer, String> jobCmds = new LinkedHashMap<>();
    static int nextJobId = 1;

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        while (true) {
            // Reap before every prompt — Done lines appear here, before the $
            reapJobs();

            System.out.print("$ ");
            System.out.flush();
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) {
                continue;
            }

            List<String> tokens = tokenize(input);
            if (tokens.isEmpty()) {
                continue;
            }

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

            if (cmd.isEmpty()) {
                continue;
            }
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
                if (f.getParentFile() != null) {
                    f.getParentFile().mkdirs();
                }
                System.setOut(new PrintStream(new java.io.FileOutputStream(f, appendOut)));
            }
            if (stderrFile != null) {
                File f = new File(stderrFile);
                if (f.getParentFile() != null) {
                    f.getParentFile().mkdirs();
                }
                System.setErr(new PrintStream(new java.io.FileOutputStream(f, appendErr)));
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

            System.out.flush();
            System.err.flush();
            System.setOut(origOut);
            System.setErr(origErr);
        }
    }

    /**
     * Reap completed jobs: print Done for each (no trailing &), then remove. Only called before the
     * prompt — NOT inside handleJobs().
     */
    static void reapJobs() {
        List<Integer> keys = new ArrayList<>(jobs.keySet());
        int size = keys.size();
        List<Integer> toRemove = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            int jid = keys.get(i);
            if (!jobs.get(jid).isAlive()) {
                char marker;
                if (i == size - 1) {
                    marker = '+';
                } else if (i == size - 2) {
                    marker = '-';
                } else {
                    marker = ' ';
                }
                System.out.println(
                        "["
                                + jid
                                + "]"
                                + marker
                                + "  "
                                + String.format("%-24s", "Done")
                                + jobCmds.get(jid));
                toRemove.add(jid);
            }
        }

        for (int jid : toRemove) {
            jobs.remove(jid);
            jobCmds.remove(jid);
        }

        if (!toRemove.isEmpty()) {
            System.out.flush();
        }
    }

    /**
     * jobs builtin: single pass over all jobs in order. Shows Running and Done interleaved by job
     * number. Done jobs are removed after display.
     */
    static void handleJobs() {
        List<Integer> keys = new ArrayList<>(jobs.keySet());
        int size = keys.size();
        List<Integer> toRemove = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            int jid = keys.get(i);
            boolean alive = jobs.get(jid).isAlive();

            char marker;
            if (i == size - 1) {
                marker = '+';
            } else if (i == size - 2) {
                marker = '-';
            } else {
                marker = ' ';
            }

            if (alive) {
                System.out.println(
                        "["
                                + jid
                                + "]"
                                + marker
                                + "  "
                                + String.format("%-24s", "Running")
                                + jobCmds.get(jid)
                                + " &");
            } else {
                System.out.println(
                        "["
                                + jid
                                + "]"
                                + marker
                                + "  "
                                + String.format("%-24s", "Done")
                                + jobCmds.get(jid));
                toRemove.add(jid);
            }
        }

        for (int jid : toRemove) {
            jobs.remove(jid);
            jobCmds.remove(jid);
        }
    }

    static int allocateJobId() {
        for (int i = 1; i < nextJobId; i++) {
            if (!jobs.containsKey(i)) {
                return i;
            }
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
        System.out.flush();
    }

    static List<String> tokenize(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int i = 0;
        while (i < input.length()) {
            char c = input.charAt(i);
            if (c == '\'') {
                i++;
                while (i < input.length() && input.charAt(i) != '\'') {
                    cur.append(input.charAt(i++));
                }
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
                            cur.append('\\');
                            cur.append(next);
                            i += 2;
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
                } else {
                    i++;
                }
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
        if (cur.length() > 0) {
            tokens.add(cur.toString());
        }
        return tokens;
    }

    static void handleCd(String arg) {
        Path target;
        if (arg.equals("~") || arg.isEmpty()) {
            target =
                    Path.of(
                            System.getenv("HOME") != null
                                    ? System.getenv("HOME")
                                    : System.getProperty("user.home"));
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
            if (path != null) {
                System.out.println(cmd + " is " + path);
            } else {
                System.out.println(cmd + ": not found");
            }
        }
    }

    static String findInPath(String cmd) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return null;
        }
        for (String dir : pathEnv.split(File.pathSeparator)) {
            File f = new File(dir, cmd);
            if (f.exists() && f.canExecute()) {
                return f.getAbsolutePath();
            }
        }
        return null;
    }

    static void runExternal(
            List<String> tokens,
            String stdoutFile,
            String stderrFile,
            boolean appendOut,
            boolean appendErr)
            throws Exception {
        String path = findInPath(tokens.get(0));
        if (path == null) {
            System.err.println(tokens.get(0) + ": command not found");
            return;
        }
        ProcessBuilder pb = new ProcessBuilder(tokens);
        pb.directory(cwd.toFile());

        if (stdoutFile != null) {
            File f = new File(stdoutFile);
            if (f.getParentFile() != null) {
                f.getParentFile().mkdirs();
            }
            pb.redirectOutput(
                    appendOut
                            ? ProcessBuilder.Redirect.appendTo(f)
                            : ProcessBuilder.Redirect.to(f));
        } else {
            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        }

        if (stderrFile != null) {
            File f = new File(stderrFile);
            if (f.getParentFile() != null) {
                f.getParentFile().mkdirs();
            }
            pb.redirectError(
                    appendErr
                            ? ProcessBuilder.Redirect.appendTo(f)
                            : ProcessBuilder.Redirect.to(f));
        } else {
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
        }

        pb.start().waitFor();
    }
}
