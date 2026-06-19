import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;

public class Main {

    // Helper class to store dynamic background job information
    private static class Job {
        int jobId;
        long pid;
        Process process;
        String command;

        Job(int jobId, long pid, Process process, String command) {
            this.jobId = jobId;
            this.pid = pid;
            this.process = process;
            this.command = command;
        }
    }

    private static String findExecutable(String command) {
        String pathEnv = System.getenv("PATH");

        if (pathEnv == null) {
            return null;
        }

        String[] directories = pathEnv.split(File.pathSeparator);

        for (String dir : directories) {
            File file = new File(dir, command);

            if (file.exists() && file.canExecute()) {
                return file.getAbsolutePath();
            }
        }

        return null;
    }

    private static List<String> parseCommand(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            // Inside single quotes: everything is literal except '
            if (inSingleQuotes) {
                if (c == '\'') {
                    inSingleQuotes = false;
                } else {
                    current.append(c);
                }
                continue;
            }

            // Inside double quotes
            if (inDoubleQuotes) {
                if (c == '"') {
                    inDoubleQuotes = false;
                    continue;
                }

                if (c == '\\' && i + 1 < input.length()) {
                    char next = input.charAt(i + 1);

                    // Only \" and \\ are special in this stage
                    if (next == '"' || next == '\\') {
                        current.append(next);
                        i++;
                    } else {
                        current.append('\\');
                        current.append(next);
                        i++;
                    }
                    continue;
                }

                current.append(c);
                continue;
            }

            // Outside quotes
            if (c == '\'') {
                inSingleQuotes = true;
            } else if (c == '"') {
                inDoubleQuotes = true;
            } else if (c == '\\') {
                if (i + 1 < input.length()) {
                    current.append(input.charAt(i + 1));
                    i++;
                }
            } else if (Character.isWhitespace(c)) {
                if (current.length() > 0) {
                    args.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }

        if (current.length() > 0) {
            args.add(current.toString());
        }

        return args;
    }

    private static void writeOutput(String output, String stdoutRedirect, boolean stdoutAppend) {
        try {
            if (stdoutRedirect == null) {
                System.out.print(output);
            } else {
                StandardOpenOption writeMode =
                        stdoutAppend
                                ? StandardOpenOption.APPEND
                                : StandardOpenOption.TRUNCATE_EXISTING;
                Files.writeString(
                        Path.of(stdoutRedirect), output, StandardOpenOption.CREATE, writeMode);
            }
        } catch (IOException e) {
            System.err.println(e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        Set<String> builtins = Set.of("echo", "exit", "type", "pwd", "cd", "jobs");

        String currentDir = System.getProperty("user.dir");

        // 1. Create a jobs list state tracker
        List<Job> jobsList = new ArrayList<>();
        int nextJobId = 1;

        while (true) {
            System.out.print("$ ");

            if (!scanner.hasNextLine()) {
                break;
            }

            // 3. Save the original command line line input
            String originalInput = scanner.nextLine();

            if (originalInput.trim().isEmpty()) {
                continue;
            }

            List<String> parsed = parseCommand(originalInput);

            if (parsed.isEmpty()) {
                continue;
            }

            String stdoutRedirect = null;
            boolean stdoutAppend = false;
            String stderrRedirect = null;
            boolean stderrAppend = false;

            for (int i = 0; i < parsed.size(); i++) {

                String token = parsed.get(i);

                if (token.equals(">>") || token.equals("1>>")) {

                    if (i + 1 < parsed.size()) {
                        stdoutRedirect = parsed.get(i + 1);
                        stdoutAppend = true;
                    }

                    parsed = new ArrayList<>(parsed.subList(0, i));
                    break;
                }

                if (token.equals(">") || token.equals("1>")) {

                    if (i + 1 < parsed.size()) {
                        stdoutRedirect = parsed.get(i + 1);
                    }

                    parsed = new ArrayList<>(parsed.subList(0, i));
                    break;
                }

                if (token.equals("2>>")) {

                    if (i + 1 < parsed.size()) {
                        stderrRedirect = parsed.get(i + 1);
                        stderrAppend = true;
                    }

                    parsed = new ArrayList<>(parsed.subList(0, i));
                    break;
                }

                if (token.equals("2>")) {

                    if (i + 1 < parsed.size()) {
                        stderrRedirect = parsed.get(i + 1);
                    }

                    parsed = new ArrayList<>(parsed.subList(0, i));
                    break;
                }
            }

            // Always ensure the stderr file exists/is prepared immediately if requested
            if (stderrRedirect != null) {
                if (stderrAppend) {
                    Files.writeString(
                            Path.of(stderrRedirect),
                            "",
                            StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND);
                } else {
                    Files.writeString(
                            Path.of(stderrRedirect),
                            "",
                            StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING);
                }
            }

            // Detect background execution flag
            boolean background = false;
            if (!parsed.isEmpty() && parsed.get(parsed.size() - 1).equals("&")) {
                background = true;
                parsed.remove(parsed.size() - 1);
            }

            if (parsed.isEmpty()) {
                continue;
            }

            String command = parsed.get(0);

            // exit
            if (command.equals("exit")) {
                break;
            }

            // 4. Implement jobs builtin with process reaping logic
            else if (command.equals("jobs")) {
                List<Job> remainingJobs = new ArrayList<>();
                int total = jobsList.size();

                for (int i = 0; i < total; i++) {
                    Job job = jobsList.get(i);
                    String marker;

                    if (total == 1) {
                        marker = "+";
                    } else if (i == total - 1) {
                        marker = "+";
                    } else if (i == total - 2) {
                        marker = "-";
                    } else {
                        marker = " ";
                    }

                    if (job.process.isAlive()) {
                        String formattedStatus = String.format("%-24s", "Running");
                        System.out.println(
                                "["
                                        + job.jobId
                                        + "]"
                                        + marker
                                        + "  "
                                        + formattedStatus
                                        + job.command);
                        remainingJobs.add(job);
                    } else {
                        job.process.waitFor(); // reap zombie process descriptors

                        String formattedStatus = String.format("%-24s", "Done");
                        String doneCommand = job.command;
                        if (doneCommand.endsWith("&")) {
                            doneCommand = doneCommand.substring(0, doneCommand.length() - 1).trim();
                        }

                        System.out.println(
                                "["
                                        + job.jobId
                                        + "]"
                                        + marker
                                        + "  "
                                        + formattedStatus
                                        + doneCommand);
                    }
                }

                jobsList = remainingJobs;
                continue;
            }

            // echo
            else if (command.equals("echo")) {

                StringBuilder output = new StringBuilder();

                for (int i = 1; i < parsed.size(); i++) {

                    if (i > 1) {
                        output.append(" ");
                    }

                    output.append(parsed.get(i));
                }

                output.append("\n");

                writeOutput(output.toString(), stdoutRedirect, stdoutAppend);
            }

            // pwd
            else if (command.equals("pwd")) {
                writeOutput(currentDir + "\n", stdoutRedirect, stdoutAppend);
            }

            // cd
            else if (command.equals("cd")) {

                if (parsed.size() < 2) {
                    continue;
                }

                String targetPath = parsed.get(1);

                String home = System.getenv("HOME");

                if (targetPath.equals("~")) {
                    targetPath = home;
                } else if (targetPath.startsWith("~/")) {
                    targetPath = home + targetPath.substring(1);
                }

                File targetDir;

                if (new File(targetPath).isAbsolute()) {
                    targetDir = new File(targetPath);
                } else {
                    targetDir = new File(currentDir, targetPath);
                }

                if (targetDir.exists() && targetDir.isDirectory()) {
                    currentDir = targetDir.getCanonicalPath();
                } else {
                    String err = "cd: " + parsed.get(1) + ": No such file or directory\n";

                    if (stderrRedirect == null) {
                        System.err.print(err);
                    } else {
                        StandardOpenOption errMode =
                                stderrAppend
                                        ? StandardOpenOption.APPEND
                                        : StandardOpenOption.TRUNCATE_EXISTING;
                        Files.writeString(
                                Path.of(stderrRedirect), err, StandardOpenOption.CREATE, errMode);
                    }
                }
            }

            // type
            else if (command.equals("type")) {

                if (parsed.size() < 2) {
                    continue;
                }

                String cmd = parsed.get(1);

                String output;

                if (builtins.contains(cmd)) {

                    output = cmd + " is a shell builtin\n";

                } else {

                    String executablePath = findExecutable(cmd);

                    if (executablePath != null) {
                        output = cmd + " is " + executablePath + "\n";
                    } else {
                        output = cmd + ": not found\n";
                    }
                }

                writeOutput(output, stdoutRedirect, stdoutAppend);
            }

            // external command
            else {

                String[] argsArray = parsed.toArray(new String[0]);

                if (findExecutable(command) != null) {

                    ProcessBuilder pb = new ProcessBuilder(argsArray);
                    pb.directory(new File(currentDir));

                    // 2. Register background process metadata upon creation
                    if (background) {
                        if (stdoutRedirect != null) {
                            if (stdoutAppend) {
                                pb.redirectOutput(
                                        ProcessBuilder.Redirect.appendTo(new File(stdoutRedirect)));
                            } else {
                                pb.redirectOutput(
                                        ProcessBuilder.Redirect.to(new File(stdoutRedirect)));
                            }
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }

                        if (stderrRedirect != null) {
                            if (stderrAppend) {
                                pb.redirectError(
                                        ProcessBuilder.Redirect.appendTo(new File(stderrRedirect)));
                            } else {
                                pb.redirectError(
                                        ProcessBuilder.Redirect.to(new File(stderrRedirect)));
                            }
                        } else {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }

                        Process process = pb.start();

                        // Track the new job object, preserving stripped raw input text
                        jobsList.add(
                                new Job(nextJobId, process.pid(), process, originalInput.strip()));

                        System.out.println("[" + nextJobId + "] " + process.pid());
                        nextJobId++;
                        continue;
                    }

                    // Synchronous Execution flow
                    Process process = pb.start();

                    String stdout = new String(process.getInputStream().readAllBytes());

                    String stderr = new String(process.getErrorStream().readAllBytes());

                    if (stdoutRedirect == null) {

                        System.out.print(stdout);

                    } else {
                        StandardOpenOption writeMode =
                                stdoutAppend
                                        ? StandardOpenOption.APPEND
                                        : StandardOpenOption.TRUNCATE_EXISTING;
                        Files.writeString(
                                Path.of(stdoutRedirect),
                                stdout,
                                StandardOpenOption.CREATE,
                                writeMode);
                    }

                    if (!stderr.isEmpty()) {

                        if (stderrRedirect == null) {

                            System.err.print(stderr);

                        } else {
                            StandardOpenOption errMode =
                                    stderrAppend
                                            ? StandardOpenOption.APPEND
                                            : StandardOpenOption.TRUNCATE_EXISTING;
                            Files.writeString(
                                    Path.of(stderrRedirect),
                                    stderr,
                                    StandardOpenOption.CREATE,
                                    errMode);
                        }
                    }

                    process.waitFor();

                } else {
                    System.out.println(command + ": command not found");
                }
            }
        }

        scanner.close();
    }
}
