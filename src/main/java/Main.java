import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

public class Main {
    private static int nextJobNumber = 1;

    private static class Job {
        int id;
        long pid;
        String command;
        Process process;

        Job(int id, long pid, String command, Process process) {
            this.id = id;
            this.pid = pid;
            this.command = command;
            this.process = process;
        }
    }

    private static final List<Job> jobsList = new ArrayList<>();

    private static void reapJobs(boolean printAll) {
        if (jobsList.isEmpty()) {
            return;
        }
        int currentId = -1;
        int previousId = -1;
        for (int i = jobsList.size() - 1; i >= 0; i--) {
            Job j = jobsList.get(i);
            if (currentId == -1) {
                currentId = j.id;
            } else if (previousId == -1) {
                previousId = j.id;
                break;
            }
        }
        List<Job> toRemove = new ArrayList<>();
        for (Job job : jobsList) {
            boolean alive = job.process.isAlive();
            String status = alive ? "Running" : "Done";

            if (printAll || !alive) {
                char marker = ' ';
                if (job.id == currentId) {
                    marker = '+';
                } else if (job.id == previousId) {
                    marker = '-';
                }
                String displayCommand = job.command;
                if (!alive) {
                    if (displayCommand.endsWith("&")) {
                        displayCommand = displayCommand.substring(0, displayCommand.length() - 1).trim();
                    }
                }
                System.out.printf("[%d]%c  %-24s%s\n", job.id, marker, status, displayCommand);
            }

            if (!alive) {
                toRemove.add(job);
            }
        }
        jobsList.removeAll(toRemove);
    }

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            reapJobs(false);
            System.out.print("$ ");
            if (!scanner.hasNextLine()) {
                break;
            }
            String line = scanner.nextLine();
            String input = line.trim();

            if (input.equals("exit")) {
                break;
            } else if (input.equals("pwd")) {
                System.out.println(System.getProperty("user.dir"));
            } else if (input.startsWith("cd ")) {
                String dirString = input.substring(3).trim();
                if (dirString.startsWith("~")) {
                    String home = System.getenv("HOME");
                    if (home != null) {
                        dirString = home + dirString.substring(1);
                    }
                }
                Path currentDir = Path.of(System.getProperty("user.dir"));
                Path newDir = currentDir.resolve(dirString).normalize();
                if (Files.isDirectory(newDir)) {
                    System.setProperty("user.dir", newDir.toString());
                } else {
                    System.out.println("cd: " + dirString + ": No such file or directory");
                }
            } else if (input.equals("echo")) {
                System.out.println();
            } else if (input.startsWith("echo ")) {
                // Only handle echo as builtin when NOT in a pipeline
                if (!input.contains("|")) {
                    handleEchoBuiltin(input);
                } else {
                    handlePipeline(line);
                }
            } else if (input.equals("jobs")) {
                reapJobs(true);
            } else if (input.startsWith("type ")) {
                String cmdArgs = input.substring(5);
                List<String> typeParts = parseArguments(cmdArgs);
                if (typeParts.isEmpty()) continue;
                String cmd = typeParts.get(0);
                if (cmd.equals("echo") || cmd.equals("exit") || cmd.equals("type") ||
                    cmd.equals("pwd") || cmd.equals("cd") || cmd.equals("jobs")) {
                    System.out.println(cmd + " is a shell builtin");
                } else {
                    String pathStr = getExecutablePath(cmd);
                    if (pathStr != null) {
                        System.out.println(cmd + " is " + pathStr);
                    } else {
                        System.out.println(cmd + ": not found");
                    }
                }
            } else if (input.contains("|")) {
                handlePipeline(line);
            } else {
                executeSingleCommand(line);
            }
        }
    }

    private static void handleEchoBuiltin(String input) {
        List<String> echoParts = parseArguments(input.substring(5));
        String outPath = null;
        boolean isErrorRedirect = false;
        boolean isAppend = false;
        for (int i = 0; i < echoParts.size(); i++) {
            String token = echoParts.get(i);
            if (token.equals(">") || token.equals("1>")) {
                if (i + 1 < echoParts.size()) outPath = echoParts.get(i + 1);
                echoParts.subList(i, echoParts.size()).clear();
                break;
            } else if (token.equals(">>") || token.equals("1>>")) {
                if (i + 1 < echoParts.size()) outPath = echoParts.get(i + 1);
                isAppend = true;
                echoParts.subList(i, echoParts.size()).clear();
                break;
            } else if (token.equals("2>")) {
                if (i + 1 < echoParts.size()) outPath = echoParts.get(i + 1);
                isErrorRedirect = true;
                echoParts.subList(i, echoParts.size()).clear();
                break;
            } else if (token.equals("2>>")) {
                if (i + 1 < echoParts.size()) outPath = echoParts.get(i + 1);
                isErrorRedirect = true;
                isAppend = true;
                echoParts.subList(i, echoParts.size()).clear();
                break;
            }
        }
        String output = String.join(" ", echoParts);
        if (outPath != null && !isErrorRedirect) {
            try {
                if (isAppend) {
                    Files.writeString(Path.of(outPath), output + "\n",
                            java.nio.file.StandardOpenOption.CREATE,
                            java.nio.file.StandardOpenOption.APPEND);
                } else {
                    Files.writeString(Path.of(outPath), output + "\n");
                }
            } catch (Exception ignored) {}
        } else if (outPath != null && isErrorRedirect) {
            try {
                if (isAppend) {
                    Files.writeString(Path.of(outPath), "",
                            java.nio.file.StandardOpenOption.CREATE,
                            java.nio.file.StandardOpenOption.APPEND);
                } else {
                    Files.writeString(Path.of(outPath), "");
                }
            } catch (Exception ignored) {}
            System.out.println(output);
        } else {
            System.out.println(output);
        }
    }

    private static void executeSingleCommand(String line) {
        String input = line.trim();
        List<String> parts = parseArguments(input);
        if (parts.isEmpty()) return;

        boolean runInBackground = false;
        if (parts.get(parts.size() - 1).equals("&")) {
            runInBackground = true;
            parts.remove(parts.size() - 1);
        }
        if (parts.isEmpty()) return;

        String outFile = null;
        String errFile = null;
        boolean isAppend = false;
        boolean isErrAppend = false;

        for (int i = 0; i < parts.size(); i++) {
            String token = parts.get(i);
            if (token.equals(">") || token.equals("1>")) {
                if (i + 1 < parts.size()) outFile = parts.get(i + 1);
                parts.subList(i, parts.size()).clear();
                break;
            } else if (token.equals(">>") || token.equals("1>>")) {
                if (i + 1 < parts.size()) outFile = parts.get(i + 1);
                isAppend = true;
                parts.subList(i, parts.size()).clear();
                break;
            } else if (token.equals("2>")) {
                if (i + 1 < parts.size()) errFile = parts.get(i + 1);
                parts.subList(i, parts.size()).clear();
                break;
            } else if (token.equals("2>>")) {
                if (i + 1 < parts.size()) errFile = parts.get(i + 1);
                isErrAppend = true;
                parts.subList(i, parts.size()).clear();
                break;
            }
        }

        String cmd = parts.get(0);
        String pathStr = getExecutablePath(cmd);
        if (pathStr != null) {
            try {
                ProcessBuilder pb = new ProcessBuilder(parts);
                pb.directory(new File(System.getProperty("user.dir")));

                if (outFile != null) {
                    if (isAppend) pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(outFile)));
                    else pb.redirectOutput(new File(outFile));
                    pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                } else if (errFile != null) {
                    pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                    if (isErrAppend) {
                        pb.redirectError(ProcessBuilder.Redirect.appendTo(new File(errFile)));
                    } else {
                        pb.redirectError(new File(errFile));
                    }
                } else {
                    pb.inheritIO();
                }

                Process p = pb.start();
                if (runInBackground) {
                    System.out.println("[" + nextJobNumber + "] " + p.pid());
                    jobsList.add(new Job(nextJobNumber, p.pid(), line.trim(), p));
                    nextJobNumber++;
                } else {
                    p.waitFor();
                }
            } catch (Exception e) {
                System.out.println(cmd + ": " + e.getMessage());
            }
        } else {
            String commandName = runInBackground
                    ? line.substring(0, line.lastIndexOf('&')).trim()
                    : input;
            System.out.println(commandName + ": command not found");
        }
    }

    private static void handlePipeline(String line) {
        String input = line.trim();
        boolean runInBackground = input.endsWith("&");

        String pipelineInput = runInBackground ? input.substring(0, input.length() - 1).trim() : input;
        String[] pipelineParts = pipelineInput.split("\\s*\\|\\s*");

        List<List<String>> commands = new ArrayList<>();
        for (String part : pipelineParts) {
            List<String> args = parseArguments(part);
            if (!args.isEmpty()) {
                commands.add(args);
            }
        }

        if (commands.isEmpty()) return;

        try {
            List<ProcessBuilder> builders = new ArrayList<>();

            for (int i = 0; i < commands.size(); i++) {
                List<String> cmdArgs = commands.get(i);
                String cmdName = cmdArgs.get(0);

                if (isBuiltin(cmdName)) {
                    // For built-ins in pipeline, we create a small Java process that runs the builtin
                    // This is a simple but effective way for this stage
                    List<String> wrapper = new ArrayList<>();
                    wrapper.add("java");
                    wrapper.add("-cp");
                    wrapper.add(System.getProperty("java.class.path"));
                    wrapper.add("Main$BuiltinRunner");
                    wrapper.add(cmdName);
                    wrapper.addAll(cmdArgs.subList(1, cmdArgs.size()));
                    ProcessBuilder pb = new ProcessBuilder(wrapper);
                    pb.directory(new File(System.getProperty("user.dir")));
                    builders.add(pb);
                } else {
                    String pathStr = getExecutablePath(cmdName);
                    if (pathStr == null) {
                        System.out.println(cmdName + ": command not found");
                        return;
                    }
                    ProcessBuilder pb = new ProcessBuilder(cmdArgs);
                    pb.directory(new File(System.getProperty("user.dir")));
                    builders.add(pb);
                }
            }

            List<Process> processes = ProcessBuilder.startPipeline(builders);

            if (!runInBackground) {
                processes.get(processes.size() - 1).waitFor();
            } else {
                Process last = processes.get(processes.size() - 1);
                System.out.println("[" + nextJobNumber + "] " + last.pid());
                jobsList.add(new Job(nextJobNumber, last.pid(), line.trim(), last));
                nextJobNumber++;
            }
        } catch (Exception e) {
            System.out.println("pipeline: " + e.getMessage());
        }
    }

    private static boolean isBuiltin(String cmd) {
        return cmd.equals("echo") || cmd.equals("pwd") || cmd.equals("cd") ||
               cmd.equals("jobs") || cmd.equals("type") || cmd.equals("exit");
    }

    // Helper class to run builtins from a separate process for pipelines
    public static class BuiltinRunner {
        public static void main(String[] args) {
            String builtin = args[0];
            String[] builtinArgs = new String[args.length - 1];
            System.arraycopy(args, 1, builtinArgs, 0, builtinArgs.length);

            if (builtin.equals("echo")) {
                String output = String.join(" ", builtinArgs);
                System.out.println(output);
            } else if (builtin.equals("pwd")) {
                System.out.println(System.getProperty("user.dir"));
            }
            // Add other builtins if needed in future stages
            System.exit(0);
        }
    }

    private static String getExecutablePath(String command) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(File.pathSeparator)) {
                Path path = Path.of(dir, command);
                if (Files.isRegularFile(path) && Files.isExecutable(path)) {
                    return path.toString();
                }
            }
        }
        return null;
    }

    private static List<String> parseArguments(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder currentArg = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;
        boolean inWord = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (c == '\\' && !inSingleQuotes) {
                if (inDoubleQuotes) {
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);
                        if (next == '\\' || next == '"' || next == '$' || next == '`') {
                            currentArg.append(next);
                            i++;
                            inWord = true;
                        } else {
                            currentArg.append(c);
                            inWord = true;
                        }
                    } else {
                        currentArg.append(c);
                        inWord = true;
                    }
                } else {
                    if (i + 1 < input.length()) {
                        currentArg.append(input.charAt(i + 1));
                        i++;
                        inWord = true;
                    } else {
                        currentArg.append(c);
                        inWord = true;
                    }
                }
            } else if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                inWord = true;
            } else if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                inWord = true;
            } else if (c == ' ' && !inSingleQuotes && !inDoubleQuotes) {
                if (inWord) {
                    args.add(currentArg.toString());
                    currentArg.setLength(0);
                    inWord = false;
                }
            } else {
                currentArg.append(c);
                inWord = true;
            }
        }

        if (inWord) {
            args.add(currentArg.toString());
        }

        return args;
    }
}