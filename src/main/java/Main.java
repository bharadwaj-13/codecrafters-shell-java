import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

public class Main {

    static Path currentDir = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
    static int nextJobNumber = 1;

    record Job(int number, Process process, String command, Thread outputThread) {}

    static List<Job> jobs = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        while (true) {
            reapCompletedJobs();  // Clean up finished jobs

            System.out.print("$ ");
            System.out.flush();
            if (!scanner.hasNextLine()) break;
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) continue;

            if (input.contains("|")) {
                executePipeline(input);
                continue;
            }

            // Single command handling
            List<String> tokens = parseArgs(input);
            if (tokens.isEmpty()) continue;

            String outputFile = null;
            boolean outputAppend = false;
            String errorFile = null;
            boolean errorAppend = false;
            List<String> cleanTokens = new ArrayList<>();
            for (int i = 0; i < tokens.size(); i++) {
                String tok = tokens.get(i);
                if ((tok.equals(">") || tok.equals("1>")) && i + 1 < tokens.size()) {
                    outputFile = tokens.get(++i);
                    outputAppend = false;
                } else if ((tok.equals(">>") || tok.equals("1>>")) && i + 1 < tokens.size()) {
                    outputFile = tokens.get(++i);
                    outputAppend = true;
                } else if (tok.equals("2>") && i + 1 < tokens.size()) {
                    errorFile = tokens.get(++i);
                    errorAppend = false;
                } else if (tok.equals("2>>") && i + 1 < tokens.size()) {
                    errorFile = tokens.get(++i);
                    errorAppend = true;
                } else {
                    cleanTokens.add(tok);
                }
            }
            tokens = cleanTokens;
            if (tokens.isEmpty()) continue;

            boolean background = !tokens.isEmpty() && tokens.get(tokens.size() - 1).equals("&");
            if (background) tokens = new ArrayList<>(tokens.subList(0, tokens.size() - 1));
            if (tokens.isEmpty()) continue;

            String command = tokens.get(0);
            List<String> cmdArgs = tokens.subList(1, tokens.size());

            Set<String> builtins = Set.of("echo", "exit", "type", "pwd", "cd", "jobs");

            if (command.equals("exit")) {
                int code = cmdArgs.isEmpty() ? 0 : Integer.parseInt(cmdArgs.get(0));
                System.exit(code);
            } else if (command.equals("jobs")) {
                handleJobs();
            } else if (command.equals("pwd")) {
                printLine(currentDir.toString(), outputFile, outputAppend, errorFile);
            } else if (command.equals("cd")) {
                // cd logic...
                String target = cmdArgs.isEmpty() ? (System.getenv("HOME") != null ? System.getenv("HOME") : System.getProperty("user.home")) : cmdArgs.get(0);
                if ("~".equals(target)) target = System.getenv("HOME") != null ? System.getenv("HOME") : System.getProperty("user.home");
                Path newDir = currentDir.resolve(target).normalize();
                if (Files.isDirectory(newDir)) {
                    currentDir = newDir;
                } else {
                    printErr("cd: " + target + ": No such file or directory", errorFile, errorAppend);
                }
            } else if (command.equals("echo")) {
                printLine(String.join(" ", cmdArgs), outputFile, outputAppend, errorFile);
            } else if (command.equals("type")) {
                String arg = cmdArgs.isEmpty() ? "" : cmdArgs.get(0);
                String msg = builtins.contains(arg) ?
                    arg + " is a shell builtin" :
                    (findInPath(arg) != null ? arg + " is " + findInPath(arg) : arg + ": not found");
                printLine(msg, outputFile, outputAppend, errorFile);
            } else {
                executeExternal(command, cmdArgs, outputFile, outputAppend, errorFile, errorAppend, background);
            }
        }
    }

    private static void executeExternal(String command, List<String> cmdArgs,
                                        String outputFile, boolean outputAppend,
                                        String errorFile, boolean errorAppend,
                                        boolean background) throws Exception {
        String execPath = findInPath(command);
        if (execPath == null) {
            System.out.println(command + ": command not found");
            return;
        }

        ProcessBuilder pb = new ProcessBuilder();
        List<String> fullCmd = new ArrayList<>();
        fullCmd.add(execPath);
        fullCmd.addAll(cmdArgs);
        pb.command(fullCmd);
        pb.directory(currentDir.toFile());

        // For background jobs: inherit IO so output appears immediately
        if (background) {
            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
        } else if (outputFile != null) {
            pb.redirectOutput(outputAppend ? ProcessBuilder.Redirect.appendTo(new File(outputFile))
                                           : ProcessBuilder.Redirect.to(new File(outputFile)));
        } else {
            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        }

        if (errorFile != null) {
            pb.redirectError(errorAppend ? ProcessBuilder.Redirect.appendTo(new File(errorFile))
                                         : ProcessBuilder.Redirect.to(new File(errorFile)));
        } else if (!background) {
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
        }

        Process proc = pb.start();

        if (background) {
            int jobNum = nextJobNumber++;
            String cmdStr = command + (cmdArgs.isEmpty() ? "" : " " + String.join(" ", cmdArgs));
            // Start a thread to reap / clean up later if needed
            Thread outputThread = new Thread(() -> {
                try {
                    proc.waitFor();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            outputThread.start();

            jobs.add(new Job(jobNum, proc, cmdStr, outputThread));
            System.out.println("[" + jobNum + "] " + proc.pid());
        } else {
            proc.waitFor();
        }
    }

    private static void handleJobs() {
        reapCompletedJobs();
        for (int ji = 0; ji < jobs.size(); ji++) {
            Job j = jobs.get(ji);
            String marker = (ji == jobs.size() - 1) ? "+" : (ji == jobs.size() - 2) ? "-" : " ";
            String status = j.process().isAlive() ? "Running" : "Done";
            String display = j.command() + (status.equals("Running") ? " &" : "");
            System.out.printf("[%d]%s  %-24s%s%n", j.number(), marker, status, display);
        }
    }

    private static void reapCompletedJobs() {
        jobs.removeIf(j -> {
            if (!j.process().isAlive()) {
                try {
                    j.outputThread().join(100); // clean up thread
                } catch (InterruptedException ignored) {}
                return true;
            }
            return false;
        });
    }

    // === Keep all your existing helper methods: parseArgs, findInPath, printLine, printErr, executePipeline (if needed) ===
    // (Paste them here from previous version - they remain unchanged)
    
    static void printLine(String msg, String outputFile, boolean append, String errorFile) throws Exception {
        if (outputFile != null) {
            try (PrintStream ps = new PrintStream(new FileOutputStream(outputFile, append))) {
                ps.println(msg);
            }
        } else {
            System.out.println(msg);
        }
    }

    static void printErr(String msg, String errorFile, boolean append) throws Exception {
        if (errorFile != null) {
            try (PrintStream ps = new PrintStream(new FileOutputStream(errorFile, append))) {
                ps.println(msg);
            }
        } else {
            System.err.println(msg);
        }
    }

    static List<String> parseArgs(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (inSingleQuote) {
                if (c == '\'') inSingleQuote = false;
                else current.append(c);
            } else if (inDoubleQuote) {
                if (c == '"') inDoubleQuote = false;
                else if (c == '\\' && i + 1 < input.length()) {
                    char next = input.charAt(++i);
                    if (next == '"' || next == '\\') current.append(next);
                    else current.append(c);
                } else current.append(c);
            } else {
                if (c == '\\' && i + 1 < input.length()) {
                    current.append(input.charAt(++i));
                } else if (c == '\'') inSingleQuote = true;
                else if (c == '"') inDoubleQuote = true;
                else if (Character.isWhitespace(c)) {
                    if (current.length() > 0) {
                        args.add(current.toString());
                        current.setLength(0);
                    }
                } else {
                    current.append(c);
                }
            }
        }
        if (current.length() > 0) args.add(current.toString());
        return args;
    }

    static String findInPath(String command) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(File.pathSeparator)) {
            File f = new File(dir, command);
            if (f.isFile() && f.canExecute()) return f.getPath();
        }
        return null;
    }
}