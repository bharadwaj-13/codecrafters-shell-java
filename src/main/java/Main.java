import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

public class Main {
    static class Job {
        int id;
        long pid;
        Process process;
        String commandString;

        Job(int id, long pid, Process process, String commandString) {
            this.id = id;
            this.pid = pid;
            this.process = process;
            this.commandString = commandString;
        }
    }

    private static final List<Job> jobsList = new ArrayList<>();
    private static int nextJobId = 1;

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        String currentWorkingDirectory = System.getProperty("user.dir");
        while (true) {
            reapJobs(false);
            System.out.print("$ ");
            String input = scanner.nextLine();
            List<String> parsedArgs = parseArguments(input);
            if (parsedArgs.isEmpty()) {
                continue;
            }

            // Extract redirections
            String outputFile = null;
            boolean redirectOutput = false;
            boolean appendOutput = false;
            String errorFile = null;
            boolean redirectError = false;
            boolean appendError = false;
            for (int i = 0; i < parsedArgs.size(); i++) {
                String arg = parsedArgs.get(i);
                if (arg.equals(">") || arg.equals("1>")) {
                    if (i + 1 < parsedArgs.size()) {
                        outputFile = parsedArgs.get(i + 1);
                        redirectOutput = true;
                        appendOutput = false;
                        parsedArgs.remove(i + 1);
                        parsedArgs.remove(i);
                        i--;
                    }
                } else if (arg.equals(">>") || arg.equals("1>>")) {
                    if (i + 1 < parsedArgs.size()) {
                        outputFile = parsedArgs.get(i + 1);
                        redirectOutput = true;
                        appendOutput = true;
                        parsedArgs.remove(i + 1);
                        parsedArgs.remove(i);
                        i--;
                    }
                } else if (arg.equals("2>")) {
                    if (i + 1 < parsedArgs.size()) {
                        errorFile = parsedArgs.get(i + 1);
                        redirectError = true;
                        appendError = false;
                        parsedArgs.remove(i + 1);
                        parsedArgs.remove(i);
                        i--;
                    }
                } else if (arg.equals("2>>")) {
                    if (i + 1 < parsedArgs.size()) {
                        errorFile = parsedArgs.get(i + 1);
                        redirectError = true;
                        appendError = true;
                        parsedArgs.remove(i + 1);
                        parsedArgs.remove(i);
                        i--;
                    }
                }
            }

            if (parsedArgs.isEmpty()) {
                continue;
            }

            boolean isBackground = false;
            if (parsedArgs.get(parsedArgs.size() - 1).equals("&")) {
                isBackground = true;
                parsedArgs.remove(parsedArgs.size() - 1);
            }

            if (parsedArgs.isEmpty()) {
                continue;
            }
            String command = parsedArgs.get(0);

            // Set up redirection for builtins
            PrintStream originalOut = System.out;
            PrintStream fileOut = null;
            if (redirectOutput) {
                try {
                    Path outputPath =
                            Paths.get(currentWorkingDirectory)
                                    .resolve(outputFile)
                                    .toAbsolutePath()
                                    .normalize();
                    File file = outputPath.toFile();
                    if (file.getParentFile() != null) {
                        file.getParentFile().mkdirs();
                    }
                    fileOut = new PrintStream(new FileOutputStream(file, appendOutput));
                    System.setOut(fileOut);
                } catch (Exception e) {
                    System.err.println("Redirection failed: " + e.getMessage());
                    continue;
                }
            }

            PrintStream originalErr = System.err;
            PrintStream fileErr = null;
            if (redirectError) {
                try {
                    Path errorPath =
                            Paths.get(currentWorkingDirectory)
                                    .resolve(errorFile)
                                    .toAbsolutePath()
                                    .normalize();
                    File file = errorPath.toFile();
                    if (file.getParentFile() != null) {
                        file.getParentFile().mkdirs();
                    }
                    fileErr = new PrintStream(new FileOutputStream(file, appendError));
                    System.setErr(fileErr);
                } catch (Exception e) {
                    System.err.println("Redirection failed: " + e.getMessage());
                    if (redirectOutput && fileOut != null) {
                        System.setOut(originalOut);
                        fileOut.close();
                    }
                    continue;
                }
            }

            try {
                if (command.equals("exit")) {
                    break;
                } else if (command.equals("echo")) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 1; i < parsedArgs.size(); i++) {
                        if (i > 1) {
                            sb.append(" ");
                        }
                        sb.append(parsedArgs.get(i));
                    }
                    System.out.println(sb.toString());
                } else if (command.equals("type")) {
                    if (parsedArgs.size() < 2) {
                        continue;
                    }
                    String target = parsedArgs.get(1);
                    if (target.equals("echo")
                            || target.equals("exit")
                            || target.equals("type")
                            || target.equals("pwd")
                            || target.equals("cd")
                            || target.equals("jobs")) {
                        System.out.println(target + " is a shell builtin");
                    } else {
                        String commandPath = getCommandPath(target, currentWorkingDirectory);
                        if (commandPath != null) {
                            System.out.println(target + " is " + commandPath);
                        } else {
                            System.out.println(target + ": not found");
                        }
                    }
                } else if (command.equals("pwd")) {
                    System.out.println(currentWorkingDirectory);
                } else if (command.equals("jobs")) {
                    reapJobs(true);
                } else if (command.equals("cd")) {
                    String target = parsedArgs.size() < 2 ? "" : parsedArgs.get(1);
                    Path path;
                    if (target.isEmpty() || target.startsWith("~")) {
                        String home = System.getenv("HOME");
                        if (home == null) {
                            home = System.getProperty("user.home");
                        }
                        String sub = target.isEmpty() ? "" : target.substring(1);
                        if (sub.startsWith("/") || sub.startsWith("\\")) {
                            sub = sub.substring(1);
                        }
                        path = Paths.get(home).resolve(sub);
                    } else {
                        path = Paths.get(currentWorkingDirectory).resolve(target);
                    }

                    path = path.toAbsolutePath().normalize();
                    if (Files.exists(path) && Files.isDirectory(path)) {
                        currentWorkingDirectory = path.toString();
                    } else {
                        System.out.println("cd: " + target + ": No such file or directory");
                    }
                } else {
                    String commandPath = getCommandPath(command, currentWorkingDirectory);
                    if (commandPath != null) {
                        List<String> commandList = new ArrayList<>();
                        commandList.add(command);
                        for (int i = 1; i < parsedArgs.size(); i++) {
                            commandList.add(parsedArgs.get(i));
                        }
                        try {
                            ProcessBuilder pb = new ProcessBuilder(commandList);
                            pb.directory(new File(currentWorkingDirectory));
                            if (redirectOutput) {
                                Path outputPath =
                                        Paths.get(currentWorkingDirectory)
                                                .resolve(outputFile)
                                                .toAbsolutePath()
                                                .normalize();
                                File file = outputPath.toFile();
                                if (file.getParentFile() != null) {
                                    file.getParentFile().mkdirs();
                                }
                                if (appendOutput) {
                                    pb.redirectOutput(ProcessBuilder.Redirect.appendTo(file));
                                } else {
                                    pb.redirectOutput(ProcessBuilder.Redirect.to(file));
                                }
                            } else {
                                pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                            }
                            if (redirectError) {
                                Path errorPath =
                                        Paths.get(currentWorkingDirectory)
                                                .resolve(errorFile)
                                                .toAbsolutePath()
                                                .normalize();
                                File file = errorPath.toFile();
                                if (file.getParentFile() != null) {
                                    file.getParentFile().mkdirs();
                                }
                                if (appendError) {
                                    pb.redirectError(ProcessBuilder.Redirect.appendTo(file));
                                } else {
                                    pb.redirectError(ProcessBuilder.Redirect.to(file));
                                }
                            } else {
                                pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                            }
                            pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                            Process p = pb.start();
                            if (isBackground) {
                                long pid = p.pid();
                                int jobId = nextJobId++;
                                String commandStr = String.join(" ", commandList);
                                jobsList.add(new Job(jobId, pid, p, commandStr));
                                System.out.println("[" + jobId + "] " + pid);
                            } else {
                                p.waitFor();
                            }
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    } else {
                        System.out.println(command + ": command not found");
                    }
                }
            } finally {
                if (redirectOutput && fileOut != null) {
                    System.out.flush();
                    System.setOut(originalOut);
                    fileOut.close();
                }
                if (redirectError && fileErr != null) {
                    System.err.flush();
                    System.setErr(originalErr);
                    fileErr.close();
                }
            }
        }
    }

    private static List<String> parseArguments(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder currentArg = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;
        boolean inArgument = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (!inSingleQuotes && !inDoubleQuotes) {
                if (c == '\\') {
                    if (i + 1 < input.length()) {
                        i++;
                        char nextChar = input.charAt(i);
                        currentArg.append(nextChar);
                        inArgument = true;
                    }
                } else if (c == '&') {
                    if (inArgument) {
                        args.add(currentArg.toString());
                        currentArg.setLength(0);
                    }
                    args.add("&");
                    inArgument = false;
                } else if (c == ' ' || c == '\t') {
                    if (inArgument) {
                        args.add(currentArg.toString());
                        currentArg.setLength(0);
                        inArgument = false;
                    }
                } else if (c == '\'') {
                    inSingleQuotes = true;
                    inArgument = true;
                } else if (c == '"') {
                    inDoubleQuotes = true;
                    inArgument = true;
                } else {
                    currentArg.append(c);
                    inArgument = true;
                }
            } else if (inSingleQuotes) {
                if (c == '\'') {
                    inSingleQuotes = false;
                } else {
                    currentArg.append(c);
                    inArgument = true;
                }
            } else if (inDoubleQuotes) {
                if (c == '\\') {
                    if (i + 1 < input.length()) {
                        char nextChar = input.charAt(i + 1);
                        if (nextChar == '\\'
                                || nextChar == '"'
                                || nextChar == '$'
                                || nextChar == '`') {
                            i++;
                            currentArg.append(nextChar);
                            inArgument = true;
                        } else {
                            currentArg.append(c);
                            inArgument = true;
                        }
                    } else {
                        currentArg.append(c);
                        inArgument = true;
                    }
                } else if (c == '"') {
                    inDoubleQuotes = false;
                } else {
                    currentArg.append(c);
                    inArgument = true;
                }
            }
        }
        if (inArgument) {
            args.add(currentArg.toString());
        }
        return args;
    }

    private static String getCommandPath(String command, String currentWorkingDirectory) {
        if (command.contains("/") || command.contains(File.separator)) {
            Path path =
                    Paths.get(currentWorkingDirectory)
                            .resolve(command)
                            .toAbsolutePath()
                            .normalize();
            if (Files.isRegularFile(path) && Files.isExecutable(path)) {
                return path.toString();
            }
            return null;
        }

        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return null;
        }
        String[] directories = pathEnv.split(File.pathSeparator);
        for (String directory : directories) {
            Path path = Paths.get(directory, command);
            if (Files.isRegularFile(path) && Files.isExecutable(path)) {
                return path.toString();
            }
        }
        return null;
    }

    private static void reapJobs(boolean printRunning) {
        int lastActiveIdx = jobsList.size() - 1;
        int prevActiveIdx = jobsList.size() - 2;

        for (int i = 0; i < jobsList.size(); i++) {
            Job job = jobsList.get(i);
            char marker = ' ';
            if (i == lastActiveIdx) {
                marker = '+';
            } else if (i == prevActiveIdx) {
                marker = '-';
            }
            if (job.process.isAlive()) {
                if (printRunning) {
                    System.out.println(
                            "["
                                    + job.id
                                    + "]"
                                    + marker
                                    + "  "
                                    + String.format("%-24s", "Running")
                                    + job.commandString
                                    + " &");
                }
            } else {
                System.out.println(
                        "["
                                + job.id
                                + "]"
                                + marker
                                + "  "
                                + String.format("%-24s", "Done")
                                + job.commandString);
            }
        }
        jobsList.removeIf(job -> !job.process.isAlive());
    }
}