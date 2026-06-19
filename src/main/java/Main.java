import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Scanner;

public class Main {
    private static File currentWorkingDirectory = new File(System.getProperty("user.dir"));

    private static class BackgroundJob {
        int jobNumber;
        Process process;
        String commandString;

        BackgroundJob(int jobNumber, Process process, String commandString) {
            this.jobNumber = jobNumber;
            this.process = process;
            this.commandString = commandString;
        }
    }

    private static final List<BackgroundJob> activeJobs = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            reapCompletedJobs(false);

            System.out.print("$ ");
            if (!scanner.hasNextLine()) {
                break;
            }
            String input = scanner.nextLine().trim();

            if (input.isEmpty()) {
                continue;
            }

            ArrayList<String> argsList = parseArguments(input);
            if (argsList.isEmpty()) {
                continue;
            }

            boolean isBackground = false;
            if (argsList.get(argsList.size() - 1).equals("&")) {
                isBackground = true;
                argsList.remove(argsList.size() - 1);
            }

            if (argsList.isEmpty()) {
                continue;
            }

            // Check if there is a pipe operator present
            int pipeIndex = argsList.indexOf("|");
            if (pipeIndex != -1) {
                handlePipeline(argsList, pipeIndex, isBackground, input);
                continue;
            }

            // Detect single command redirection
            String redirectOutFile = null;
            String redirectErrFile = null;
            boolean isAppend = false;
            int redirectIndex = -1;

            for (int i = 0; i < argsList.size(); i++) {
                String arg = argsList.get(i);
                if (arg.equals(">") || arg.equals("1>")) {
                    if (i + 1 < argsList.size()) {
                        redirectOutFile = argsList.get(i + 1);
                        redirectIndex = i;
                        isAppend = false;
                        break;
                    }
                } else if (arg.equals(">>") || arg.equals("1>>")) {
                    if (i + 1 < argsList.size()) {
                        redirectOutFile = argsList.get(i + 1);
                        redirectIndex = i;
                        isAppend = true;
                        break;
                    }
                } else if (arg.equals("2>")) {
                    if (i + 1 < argsList.size()) {
                        redirectErrFile = argsList.get(i + 1);
                        redirectIndex = i;
                        isAppend = false;
                        break;
                    }
                } else if (arg.equals("2>>")) {
                    if (i + 1 < argsList.size()) {
                        redirectErrFile = argsList.get(i + 1);
                        redirectIndex = i;
                        isAppend = true;
                        break;
                    }
                }
            }

            PrintStream originalOut = System.out;
            PrintStream originalErr = System.err;
            FileOutputStream fosOut = null;
            FileOutputStream fosErr = null;

            if (redirectIndex != -1) {
                String targetPath = (redirectOutFile != null) ? redirectOutFile : redirectErrFile;
                File file = new File(targetPath);
                if (!file.isAbsolute()) {
                    file = new File(currentWorkingDirectory, targetPath);
                }
                if (file.getParentFile() != null) {
                    file.getParentFile().mkdirs();
                }

                if (redirectOutFile != null) {
                    fosOut = new FileOutputStream(file, isAppend);
                    System.setOut(new PrintStream(fosOut));
                } else {
                    fosErr = new FileOutputStream(file, isAppend);
                    System.setErr(new PrintStream(fosErr));
                }
                argsList.remove(redirectIndex + 1);
                argsList.remove(redirectIndex);
            }

            String command = argsList.get(0);

            try {
                if (isBuiltin(command)) {
                    executeBuiltin(argsList);
                } else {
                    handleExternalCommand(
                            argsList,
                            redirectOutFile,
                            redirectErrFile,
                            isAppend,
                            isBackground,
                            input);
                }
            } finally {
                if (fosOut != null) {
                    System.out.flush();
                    fosOut.close();
                    System.setOut(originalOut);
                }
                if (fosErr != null) {
                    System.err.flush();
                    fosErr.close();
                    System.setErr(originalErr);
                }
            }
        }
    }

    private static boolean isBuiltin(String command) {
        return command.equals("echo")
                || command.equals("exit")
                || command.equals("type")
                || command.equals("pwd")
                || command.equals("cd")
                || command.equals("jobs");
    }

    private static void executeBuiltin(ArrayList<String> argsList) {
        String command = argsList.get(0);
        if (command.equals("exit")) {
            System.exit(0);
        } else if (command.equals("pwd")) {
            System.out.println(currentWorkingDirectory.getAbsolutePath());
        } else if (command.equals("cd")) {
            handleCd(argsList);
        } else if (command.equals("echo")) {
            handleEcho(argsList);
        } else if (command.equals("type")) {
            handleType(argsList);
        } else if (command.equals("jobs")) {
            reapCompletedJobs(true);
        }
    }

    private static ArrayList<String> parseArguments(String input) {
        ArrayList<String> tokens = new ArrayList<>();
        StringBuilder currentToken = new StringBuilder();
        boolean insideSingleQuotes = false;
        boolean insideDoubleQuotes = false;
        boolean hasContent = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (insideDoubleQuotes && c == '\\') {
                if (i + 1 < input.length()) {
                    char nextChar = input.charAt(i + 1);
                    if (nextChar == '"' || nextChar == '\\' || nextChar == '$') {
                        currentToken.append(nextChar);
                        i++;
                    } else {
                        currentToken.append(c);
                    }
                    hasContent = true;
                } else {
                    currentToken.append(c);
                    hasContent = true;
                }
            } else if (c == '\\' && !insideSingleQuotes && !insideDoubleQuotes) {
                if (i + 1 < input.length()) {
                    currentToken.append(input.charAt(i + 1));
                    i++;
                    hasContent = true;
                }
            } else if (c == '\'' && !insideDoubleQuotes) {
                insideSingleQuotes = !insideSingleQuotes;
                hasContent = true;
            } else if (c == '"' && !insideSingleQuotes) {
                insideDoubleQuotes = !insideDoubleQuotes;
                hasContent = true;
            } else if (c == ' ' && !insideSingleQuotes && !insideDoubleQuotes) {
                if (currentToken.length() > 0 || hasContent) {
                    tokens.add(currentToken.toString());
                    currentToken.setLength(0);
                    hasContent = false;
                }
            } else {
                currentToken.append(c);
            }
        }
        if (currentToken.length() > 0 || hasContent) {
            tokens.add(currentToken.toString());
        }
        return tokens;
    }

    private static void handleCd(ArrayList<String> argsList) {
        if (argsList.size() < 2) return;
        String targetPath = argsList.get(1);
        if (targetPath.startsWith("~")) {
            String homeDir = System.getenv("HOME");
            if (homeDir != null) {
                targetPath = targetPath.replaceFirst("~", homeDir);
            }
        }
        File targetDir =
                targetPath.startsWith("/")
                        ? new File(targetPath)
                        : new File(currentWorkingDirectory, targetPath);
        try {
            File canonicalDir = targetDir.getCanonicalFile();
            if (canonicalDir.exists() && canonicalDir.isDirectory()) {
                currentWorkingDirectory = canonicalDir;
            } else {
                System.err.println("cd: " + argsList.get(1) + ": No such file or directory");
            }
        } catch (Exception e) {
            System.err.println("cd: " + argsList.get(1) + ": No such file or directory");
        }
    }

    private static void handleEcho(ArrayList<String> argsList) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < argsList.size(); i++) {
            sb.append(argsList.get(i));
            if (i < argsList.size() - 1) {
                sb.append(" ");
            }
        }
        System.out.println(sb.toString());
    }

    private static void handleType(ArrayList<String> argsList) {
        if (argsList.size() < 2) return;
        String cmdToCheck = argsList.get(1);
        if (isBuiltin(cmdToCheck)) {
            System.out.println(cmdToCheck + " is a shell builtin");
        } else {
            String foundPath = findInPath(cmdToCheck);
            if (foundPath != null) {
                System.out.println(cmdToCheck + " is " + foundPath);
            } else {
                System.err.println(cmdToCheck + ": not found");
            }
        }
    }

    private static void reapCompletedJobs(boolean printRunning) {
        int totalJobs = activeJobs.size();
        for (int i = 0; i < totalJobs; i++) {
            BackgroundJob job = activeJobs.get(i);
            char marker = (i == totalJobs - 1) ? '+' : ((i == totalJobs - 2) ? '-' : ' ');
            if (job.process.isAlive()) {
                if (printRunning) {
                    System.out.printf(
                            "[%d]%c  %-24s%s\n",
                            job.jobNumber, marker, "Running", job.commandString);
                }
            } else {
                String displayCmd = job.commandString;
                if (displayCmd.endsWith(" &")) {
                    displayCmd = displayCmd.substring(0, displayCmd.length() - 2);
                }
                System.out.printf("[%d]%c  %-24s%s\n", job.jobNumber, marker, "Done", displayCmd);
            }
        }
        Iterator<BackgroundJob> iterator = activeJobs.iterator();
        while (iterator.hasNext()) {
            if (!iterator.next().process.isAlive()) {
                iterator.remove();
            }
        }
    }

    private static void handleExternalCommand(
            ArrayList<String> argsList,
            String redirectOutFile,
            String redirectErrFile,
            boolean isAppend,
            boolean isBackground,
            String originalInput)
            throws Exception {
        String command = argsList.get(0);
        String foundPath = findInPath(command);
        if (foundPath != null) {
            ProcessBuilder pb = new ProcessBuilder(argsList).directory(currentWorkingDirectory);
            if (redirectOutFile != null) {
                File file = new File(redirectOutFile);
                if (!file.isAbsolute()) {
                    file = new File(currentWorkingDirectory, redirectOutFile);
                }
                pb.redirectOutput(
                        isAppend
                                ? ProcessBuilder.Redirect.appendTo(file)
                                : ProcessBuilder.Redirect.to(file));
            } else {
                pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
            }

            if (redirectErrFile != null) {
                File file = new File(redirectErrFile);
                if (!file.isAbsolute()) {
                    file = new File(currentWorkingDirectory, redirectErrFile);
                }
                pb.redirectError(
                        isAppend
                                ? ProcessBuilder.Redirect.appendTo(file)
                                : ProcessBuilder.Redirect.to(file));
            } else {
                pb.redirectError(ProcessBuilder.Redirect.INHERIT);
            }

            Process process = pb.start();
            if (isBackground) {
                int assignedJobNumber = 1;
                for (BackgroundJob job : activeJobs) {
                    if (job.jobNumber >= assignedJobNumber) {
                        assignedJobNumber = job.jobNumber + 1;
                    }
                }
                System.out.println("[" + assignedJobNumber + "] " + process.pid());
                activeJobs.add(new BackgroundJob(assignedJobNumber, process, originalInput));
            } else {
                process.waitFor();
            }
        } else {
            System.err.println(command + ": command not found");
        }
    }

    private static void handlePipeline(
            ArrayList<String> argsList, int pipeIndex, boolean isBackground, String originalInput)
            throws Exception {
        ArrayList<String> firstCmdArgs = new ArrayList<>(argsList.subList(0, pipeIndex));
        ArrayList<String> secondCmdArgs =
                new ArrayList<>(argsList.subList(pipeIndex + 1, argsList.size()));

        boolean firstIsBuiltin = isBuiltin(firstCmdArgs.get(0));
        boolean secondIsBuiltin = isBuiltin(secondCmdArgs.get(0));

        // OPTIMIZATION: If both commands are external, leverage native OS pipes.
        // This flawlessly streams non-terminating commands like 'tail -f'.
        if (!firstIsBuiltin && !secondIsBuiltin) {
            ProcessBuilder pb1 =
                    new ProcessBuilder(firstCmdArgs).directory(currentWorkingDirectory);
            ProcessBuilder pb2 =
                    new ProcessBuilder(secondCmdArgs).directory(currentWorkingDirectory);

            pb1.redirectInput(ProcessBuilder.Redirect.INHERIT);
            pb1.redirectError(ProcessBuilder.Redirect.INHERIT);
            pb2.redirectOutput(ProcessBuilder.Redirect.INHERIT);
            pb2.redirectError(ProcessBuilder.Redirect.INHERIT);

            List<Process> pipelineProcesses = ProcessBuilder.startPipeline(List.of(pb1, pb2));
            Process finalProcess = pipelineProcesses.get(pipelineProcesses.size() - 1);

            if (isBackground) {
                int assignedJobNumber = 1;
                for (BackgroundJob job : activeJobs) {
                    if (job.jobNumber >= assignedJobNumber) {
                        assignedJobNumber = job.jobNumber + 1;
                    }
                }
                System.out.println("[" + assignedJobNumber + "] " + finalProcess.pid());
                activeJobs.add(new BackgroundJob(assignedJobNumber, finalProcess, originalInput));
            } else {
                for (Process p : pipelineProcesses) {
                    p.waitFor();
                }
            }
            return;
        }

        // FALLBACK: In-memory byte streaming if built-ins are mixed in.
        byte[] pipelineBuffer;
        PrintStream originalOut = System.out;
        InputStream originalIn = System.in;

        // Execution stage 1: Run left side of the pipe
        if (firstIsBuiltin) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (PrintStream pseudoOut = new PrintStream(baos, true)) {
                System.setOut(pseudoOut);
                executeBuiltin(firstCmdArgs);
            } finally {
                System.setOut(originalOut);
            }
            pipelineBuffer = baos.toByteArray();
        } else {
            ProcessBuilder pb1 =
                    new ProcessBuilder(firstCmdArgs).directory(currentWorkingDirectory);
            pb1.redirectInput(ProcessBuilder.Redirect.INHERIT);
            pb1.redirectError(ProcessBuilder.Redirect.INHERIT);
            Process p1 = pb1.start();
            try (InputStream is = p1.getInputStream()) {
                pipelineBuffer = is.readAllBytes();
            }
            p1.waitFor();
        }

        // Execution stage 2: Run right side of the pipe using stage 1 output
        if (secondIsBuiltin) {
            ByteArrayInputStream bais = new ByteArrayInputStream(pipelineBuffer);
            try {
                System.setIn(bais);
                executeBuiltin(secondCmdArgs);
            } finally {
                System.setIn(originalIn);
            }
        } else {
            ProcessBuilder pb2 =
                    new ProcessBuilder(secondCmdArgs).directory(currentWorkingDirectory);
            pb2.redirectOutput(ProcessBuilder.Redirect.INHERIT);
            pb2.redirectError(ProcessBuilder.Redirect.INHERIT);
            Process p2 = pb2.start();

            try (java.io.OutputStream os = p2.getOutputStream()) {
                os.write(pipelineBuffer);
                os.flush();
            }

            if (isBackground) {
                int assignedJobNumber = 1;
                for (BackgroundJob job : activeJobs) {
                    if (job.jobNumber >= assignedJobNumber) {
                        assignedJobNumber = job.jobNumber + 1;
                    }
                }
                System.out.println("[" + assignedJobNumber + "] " + p2.pid());
                activeJobs.add(new BackgroundJob(assignedJobNumber, p2, originalInput));
            } else {
                p2.waitFor();
            }
        }
    }

    private static String findInPath(String command) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            String[] directories = pathEnv.split(":");
            for (String dir : directories) {
                File file = new File(dir, command);
                if (file.exists() && file.canExecute()) {
                    return file.getAbsolutePath();
                }
            }
        }
        return null;
    }
}
