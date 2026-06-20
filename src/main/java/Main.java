import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Scanner;

public class Main {
    static class Job {
        int id;
        Process process;
        String command;

        public Job(int id, Process process, String command) {
            this.id = id;
            this.process = process;
            this.command = command;
        }
    }

    static ArrayList<String> historyList = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        Path currentDirectory = Path.of(System.getProperty("user.dir"));
        ArrayList<Job> jobsList = new ArrayList<>();

        while (true) {
            reapJobs(jobsList, false);
            System.out.print("$ ");
            String command = scanner.nextLine().trim();

            if (command.isEmpty()) {
                continue;
            }

            historyList.add(command);

            ArrayList<String> argsList = new ArrayList<>();
            StringBuilder currentArg = new StringBuilder();

            boolean inSingleQuote = false;
            boolean inDoubleQuote = false;

            for (int i = 0; i < command.length(); i++) {
                char c = command.charAt(i);

                if (c == '\\' && !inSingleQuote && !inDoubleQuote) {
                    if (i + 1 < command.length()) {
                        currentArg.append(command.charAt(i + 1));
                        i++;
                    }
                } else if (c == '\'' && !inDoubleQuote) {
                    inSingleQuote = !inSingleQuote;
                } else if (c == '"' && !inSingleQuote) {
                    inDoubleQuote = !inDoubleQuote;
                } else if (c == ' ' && !inSingleQuote && !inDoubleQuote) {
                    if (currentArg.length() > 0) {
                        argsList.add(currentArg.toString());
                        currentArg.setLength(0);
                    }
                } else if (c == '\\' && inDoubleQuote && (i + 1 < command.length())) {
                    char nextChar = command.charAt(i + 1);
                    if (nextChar == '"' || nextChar == '\\') {
                        currentArg.append(nextChar);
                        i++;
                    } else {
                        currentArg.append(c);
                    }
                } else {
                    currentArg.append(c);
                }
            }

            if (currentArg.length() > 0) {
                argsList.add(currentArg.toString());
            }

            String[] parts = argsList.toArray(new String[0]);
            String outputFile = null;
            String errorFile = null;
            boolean appendOutput = false;
            boolean appendError = false;
            ArrayList<String> cleanArgs = new ArrayList<>();

            for (int j = 0; j < parts.length; j++) {
                if (parts[j].equals(">") || parts[j].equals("1>")) {
                    if (j + 1 < parts.length) {
                        outputFile = parts[j + 1];
                        appendOutput = false;
                        j++;
                    }
                } else if (parts[j].equals(">>") || parts[j].equals("1>>")) {
                    if (j + 1 < parts.length) {
                        outputFile = parts[j + 1];
                        appendOutput = true;
                        j++;
                    }
                } else if (parts[j].equals("2>")) {
                    if (j + 1 < parts.length) {
                        errorFile = parts[j + 1];
                        appendError = false;
                        j++;
                    }
                } else if (parts[j].equals("2>>")) {
                    if (j + 1 < parts.length) {
                        errorFile = parts[j + 1];
                        appendError = true;
                        j++;
                    }
                } else {
                    cleanArgs.add(parts[j]);
                }
            }

            boolean runInBackground = false;
            if (!cleanArgs.isEmpty() && cleanArgs.get(cleanArgs.size() - 1).equals("&")) {
                runInBackground = true;
                cleanArgs.remove(cleanArgs.size() - 1);
            }

            if (cleanArgs.isEmpty()) {
                continue;
            }

            parts = cleanArgs.toArray(new String[0]);

            ArrayList<String[]> pipelineCommands = new ArrayList<>();
            ArrayList<String> currentPipeCmd = new ArrayList<>();

            for (int k = 0; k < parts.length; k++) {
                if (parts[k].equals("|")) {
                    pipelineCommands.add(currentPipeCmd.toArray(new String[0]));
                    currentPipeCmd.clear();
                } else {
                    currentPipeCmd.add(parts[k]);
                }
            }
            pipelineCommands.add(currentPipeCmd.toArray(new String[0]));

            if (pipelineCommands.size() > 1) {
                try {
                    String[] firstCmd = pipelineCommands.get(0);
                    boolean firstIsBuiltin =
                            firstCmd[0].matches("exit|echo|type|pwd|cd|jobs|history");

                    String[] lastCmd = pipelineCommands.get(pipelineCommands.size() - 1);
                    boolean lastIsBuiltin =
                            lastCmd[0].matches("exit|echo|type|pwd|cd|jobs|history");

                    byte[] builtinInput = null;
                    int startIdx = 0;
                    int endIdx = pipelineCommands.size();

                    if (firstIsBuiltin) {
                        builtinInput = runBuiltinForPipeline(firstCmd, currentDirectory).getBytes();
                        startIdx = 1;
                    }

                    if (lastIsBuiltin) {
                        endIdx = pipelineCommands.size() - 1;
                    }

                    java.util.List<ProcessBuilder> pbs = new java.util.ArrayList<>();
                    for (int i = startIdx; i < endIdx; i++) {
                        ProcessBuilder pb = new ProcessBuilder(pipelineCommands.get(i));
                        pb.directory(currentDirectory.toFile());
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        pbs.add(pb);
                    }

                    if (!pbs.isEmpty()) {
                        if (!lastIsBuiltin) {
                            pbs.get(pbs.size() - 1).redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        } else {
                            pbs.get(pbs.size() - 1).redirectOutput(ProcessBuilder.Redirect.DISCARD);
                        }

                        java.util.List<Process> processes = ProcessBuilder.startPipeline(pbs);

                        if (firstIsBuiltin && builtinInput != null) {
                            Process firstProcess = processes.get(0);
                            firstProcess.getOutputStream().write(builtinInput);
                            firstProcess.getOutputStream().flush();
                            firstProcess.getOutputStream().close();
                        }

                        Process lastExternal = processes.get(processes.size() - 1);
                        lastExternal.waitFor();
                    }

                    if (lastIsBuiltin) {
                        System.out.print(runBuiltinForPipeline(lastCmd, currentDirectory));
                    }

                } catch (Exception e) {
                    System.out.println("Error running pipeline: " + e.getMessage());
                }

                continue;
            }

            String cmd = parts[0];

            if (cmd.equals("exit")) {
                break;
            }

            if (errorFile != null) {
                Path errPath = currentDirectory.resolve(errorFile).normalize();
                if (appendError) {
                    Files.writeString(
                            errPath, "", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                } else {
                    Files.writeString(errPath, "");
                }
            }

            if (cmd.equals("echo")) {
                StringBuilder echoOutput = new StringBuilder();
                for (int i = 1; i < parts.length; i++) {
                    echoOutput.append(parts[i]);
                    if (i < parts.length - 1) {
                        echoOutput.append(" ");
                    }
                }

                String finalOutput = echoOutput.toString();

                if (outputFile != null) {
                    Path outPath = currentDirectory.resolve(outputFile).normalize();
                    if (appendOutput) {
                        Files.writeString(
                                outPath,
                                finalOutput + "\n",
                                StandardOpenOption.CREATE,
                                StandardOpenOption.APPEND);
                    } else {
                        Files.writeString(outPath, finalOutput + "\n");
                    }
                } else {
                    System.out.println(finalOutput);
                }
            } else if (cmd.equals("type")) {
                if (parts.length > 1) {
                    System.out.println(type(parts[1]));
                }
            } else if (cmd.equals("pwd")) {
                System.out.println(currentDirectory);
            } else if (cmd.equals("cd")) {
                if (parts.length > 1) {
                    String pathString = parts[1];

                    if (pathString.equals("~")) {
                        pathString = System.getenv("HOME");
                    }

                    Path newPath = currentDirectory.resolve(pathString).normalize();
                    if (Files.exists(newPath) && Files.isDirectory(newPath)) {
                        currentDirectory = newPath;
                    } else {
                        System.out.println("cd: " + pathString + ": No such file or directory");
                    }
                }
            } else if (cmd.equals("jobs")) {
                reapJobs(jobsList, true);

            } else if (cmd.equals("history")) {
                for (int i = 0; i < historyList.size(); i++) {
                    System.out.printf("%5d  %s\n", i + 1, historyList.get(i));
                }
            } else {
                if (getPath(cmd) != null) {
                    try {
                        ProcessBuilder pb = new ProcessBuilder(parts);
                        pb.directory(currentDirectory.toFile());

                        if (outputFile != null) {
                            File fOut = currentDirectory.resolve(outputFile).normalize().toFile();
                            if (appendOutput) {
                                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(fOut));
                            } else {
                                pb.redirectOutput(fOut);
                            }
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }

                        if (errorFile != null) {
                            File fErr = currentDirectory.resolve(errorFile).normalize().toFile();
                            if (appendError) {
                                pb.redirectError(ProcessBuilder.Redirect.appendTo(fErr));
                            } else {
                                pb.redirectError(fErr);
                            }
                        } else {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }

                        Process process = pb.start();
                        if (runInBackground) {
                            int newJobId = 1;
                            if (!jobsList.isEmpty()) {
                                newJobId = jobsList.get(jobsList.size() - 1).id + 1;
                            }
                            System.out.println("[" + newJobId + "] " + process.pid());
                            jobsList.add(new Job(newJobId, process, command));
                        } else {
                            process.waitFor();
                        }
                    } catch (Exception e) {
                        System.out.println("Error running program: " + e.getMessage());
                    }
                } else {
                    System.out.println(cmd + ": command not found");
                }
            }
        }
    }

    public static String type(String command) {
        String[] builtins = {"exit", "echo", "type", "pwd", "cd", "jobs", "history"};
        for (String b : builtins) {
            if (b.equals(command)) {
                return command + " is a shell builtin";
            }
        }

        String path = getPath(command);
        if (path != null) {
            return command + " is " + path;
        }

        return command + ": not found";
    }

    private static String getPath(String command) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isEmpty()) {
            return null;
        }

        String[] pathDirs = pathEnv.split(File.pathSeparator);
        for (String dir : pathDirs) {
            Path filePath = Path.of(dir, command);
            if (Files.isRegularFile(filePath) && Files.isExecutable(filePath)) {
                return filePath.toAbsolutePath().toString();
            }
        }

        return null;
    }

    private static void reapJobs(ArrayList<Job> jobsList, boolean isJobsCommand) {
        int totalJobs = jobsList.size();
        ArrayList<Job> completedJobs = new ArrayList<>();

        for (int i = 0; i < totalJobs; i++) {
            Job job = jobsList.get(i);
            char marker = ' ';

            if (i == totalJobs - 1) {
                marker = '+';
            } else if (i == totalJobs - 2) {
                marker = '-';
            }

            if (!job.process.isAlive()) {
                String doneCmd = job.command;
                if (doneCmd.endsWith("&")) {
                    doneCmd = doneCmd.substring(0, doneCmd.length() - 1).trim();
                }
                System.out.printf("[%d]%c  %-24s%s\n", job.id, marker, "Done", doneCmd);
                completedJobs.add(job);
            } else if (isJobsCommand) {
                System.out.printf("[%d]%c  %-24s%s\n", job.id, marker, "Running", job.command);
            }
        }

        jobsList.removeAll(completedJobs);
    }

    private static String runBuiltinForPipeline(String[] parts, Path currentDirectory) {
        String cmd = parts[0];
        if (cmd.equals("echo")) {
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i < parts.length; i++) {
                sb.append(parts[i]);
                if (i < parts.length - 1) sb.append(" ");
            }
            return sb.toString() + "\n";
        } else if (cmd.equals("pwd")) {
            return currentDirectory.toString() + "\n";
        } else if (cmd.equals("type")) {
            if (parts.length > 1) {
                return type(parts[1]) + "\n";
            }
        } else if (cmd.equals("history")) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < historyList.size(); i++) {
                sb.append(String.format("%5d  %s\n", i + 1, historyList.get(i)));
            }
            return sb.toString();
        }
        return "";
    }
}