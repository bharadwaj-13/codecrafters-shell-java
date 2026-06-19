import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import java.util.TreeMap;

public class Main {
    record Job(int id, Process process, String command) {}

    static String findInPath(String cmd) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(File.pathSeparator)) {
            File f = new File(dir, cmd);
            if (f.isFile() && f.canExecute()) return f.getAbsolutePath();
        }
        return null;
    }

    static List<String> parseArgs(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false, inDouble = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (inSingle) {
                if (c == '\'') inSingle = false;
                else current.append(c);
            } else if (inDouble) {
                if (c == '"') inDouble = false;
                else if (c == '\\'
                        && i + 1 < input.length()
                        && (input.charAt(i + 1) == '"' || input.charAt(i + 1) == '\\'))
                    current.append(input.charAt(++i));
                else current.append(c);
            } else if (c == '\'') {
                inSingle = true;
            } else if (c == '"') {
                inDouble = true;
            } else if (c == '\\') {
                if (i + 1 < input.length()) current.append(input.charAt(++i));
            } else if (c == ' ' || c == '\t') {
                if (current.length() > 0) {
                    args.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) args.add(current.toString());
        return args;
    }

    static String[] extractRedirects(List<String> parts) {
        String stdoutFile = null, stderrFile = null;
        for (int i = 0; i < parts.size() - 1; i++) {
            String p = parts.get(i);
            if (p.equals(">") || p.equals("1>")) {
                stdoutFile = parts.get(i + 1);
                parts.remove(i + 1);
                parts.remove(i--);
            } else if (p.equals(">>") || p.equals("1>>")) {
                stdoutFile = "APPEND:" + parts.get(i + 1);
                parts.remove(i + 1);
                parts.remove(i--);
            } else if (p.equals("2>")) {
                stderrFile = parts.get(i + 1);
                parts.remove(i + 1);
                parts.remove(i--);
            } else if (p.equals("2>>")) {
                stderrFile = "APPEND:" + parts.get(i + 1);
                parts.remove(i + 1);
                parts.remove(i--);
            }
        }
        return new String[] {stdoutFile, stderrFile};
    }

    static final List<String> BUILTINS = List.of("echo", "exit", "type", "pwd", "cd", "jobs");

    static void reapJobs(TreeMap<Integer, Job> jobTable, PrintStream out) {
        if (jobTable.isEmpty()) return;
        Integer lastId = jobTable.lastKey();
        List<Integer> toRemove = new ArrayList<>();
        for (Job j : jobTable.values()) {
            if (!j.process().isAlive()) {
                char marker =
                        j.id() == lastId
                                ? '+'
                                : (jobTable.lowerKey(lastId) != null
                                                && j.id() == jobTable.lowerKey(lastId)
                                        ? '-'
                                        : ' ');
                out.println(String.format("[%d]%c  %-24s%s", j.id(), marker, "Done", j.command()));
                toRemove.add(j.id());
            }
        }
        toRemove.forEach(jobTable::remove);
    }

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        File cwd = new File(System.getProperty("user.dir"));
        TreeMap<Integer, Job> jobTable = new TreeMap<>();

        while (true) {
            reapJobs(jobTable, System.out);
            System.out.print("$ ");
            System.out.flush();
            String input = scanner.nextLine().trim();
            List<String> parts = parseArgs(input);
            if (parts.isEmpty()) continue;

            // Check for background operator
            boolean background = !parts.isEmpty() && parts.get(parts.size() - 1).equals("&");
            if (background) parts.remove(parts.size() - 1);

            String[] redirects = extractRedirects(parts);
            String stdoutSpec = redirects[0], stderrSpec = redirects[1];

            if (stderrSpec != null && !stderrSpec.startsWith("APPEND:")) {
                new FileOutputStream(stderrSpec, false).close();
            }

            PrintStream out = System.out;
            if (stdoutSpec != null) {
                boolean append = stdoutSpec.startsWith("APPEND:");
                String file = append ? stdoutSpec.substring(7) : stdoutSpec;
                out = new PrintStream(new FileOutputStream(file, append));
            }

            String cmd = parts.get(0);
            String cmdLine = String.join(" ", parts);

            if (cmd.equals("jobs")) {
                Integer lastId = jobTable.isEmpty() ? null : jobTable.lastKey();
                List<Integer> toRemove = new ArrayList<>();
                for (Job j : jobTable.values()) {
                    boolean done = !j.process().isAlive();
                    char marker =
                            j.id() == lastId
                                    ? '+'
                                    : (lastId != null
                                                    && jobTable.lowerKey(lastId) != null
                                                    && j.id() == jobTable.lowerKey(lastId)
                                            ? '-'
                                            : ' ');
                    if (done) {
                        out.println(
                                String.format(
                                        "[%d]%c  %-24s%s", j.id(), marker, "Done", j.command()));
                        toRemove.add(j.id());
                    } else {
                        out.println(
                                String.format(
                                        "[%d]%c  %-24s%s &",
                                        j.id(), marker, "Running", j.command()));
                    }
                }
                toRemove.forEach(jobTable::remove);
            } else if (cmd.equals("pwd")) {
                out.println(cwd.getAbsolutePath());
            } else if (cmd.equals("cd")) {
                String dir = parts.size() > 1 ? parts.get(1) : System.getenv("HOME");
                if (dir.equals("~")) dir = System.getenv("HOME");
                File target = new File(dir).isAbsolute() ? new File(dir) : new File(cwd, dir);
                if (target.isDirectory()) cwd = target.getCanonicalFile();
                else System.err.println("cd: " + dir + ": No such file or directory");
            } else if (cmd.equals("type")) {
                String arg = parts.size() > 1 ? parts.get(1) : "";
                if (BUILTINS.contains(arg)) out.println(arg + " is a shell builtin");
                else {
                    String found = findInPath(arg);
                    if (found != null) out.println(arg + " is " + found);
                    else out.println(arg + ": not found");
                }
            } else if (cmd.equals("echo")) {
                String o = parts.size() > 1 ? String.join(" ", parts.subList(1, parts.size())) : "";
                out.println(o);
            } else if (cmd.equals("exit")) {
                int code = parts.size() > 1 ? Integer.parseInt(parts.get(1)) : 0;
                System.exit(code);
            } else {
                String execPath = findInPath(cmd);
                if (execPath != null) {
                    ProcessBuilder pb = new ProcessBuilder(parts).directory(cwd);
                    if (stdoutSpec != null) {
                        boolean append = stdoutSpec.startsWith("APPEND:");
                        pb.redirectOutput(
                                append
                                        ? ProcessBuilder.Redirect.appendTo(
                                                new File(stdoutSpec.substring(7)))
                                        : ProcessBuilder.Redirect.to(new File(stdoutSpec)));
                    } else {
                        pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                    }
                    if (stderrSpec != null) {
                        boolean append = stderrSpec.startsWith("APPEND:");
                        pb.redirectError(
                                append
                                        ? ProcessBuilder.Redirect.appendTo(
                                                new File(stderrSpec.substring(7)))
                                        : ProcessBuilder.Redirect.to(new File(stderrSpec)));
                    } else {
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                    }
                    Process p = pb.start();
                    if (background) {
                        int jobId = 1;
                        while (jobTable.containsKey(jobId)) jobId++;
                        jobTable.put(jobId, new Job(jobId, p, cmdLine));
                        System.out.println("[" + jobId + "] " + p.pid());
                    } else {
                        p.waitFor();
                    }
                } else {
                    System.out.println(cmd + ": command not found");
                }
            }

            if (out != System.out) out.close();
        }
    }
}
