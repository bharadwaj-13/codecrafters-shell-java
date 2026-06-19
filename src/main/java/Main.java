import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

public class Main {

    // Job representation
    static class Job {
        int jobId;
        long pid;                    // Process ID
        Process process;
        String command;              // Full command string for display
        boolean isBackground;

        Job(int jobId, Process process, String command, boolean isBackground) {
            this.jobId = jobId;
            this.process = process;
            this.pid = process.pid();
            this.command = command;
            this.isBackground = isBackground;
        }
    }

    private static final List<Job> jobs = new CopyOnWriteArrayList<>();
    private static int nextJobId = 1;

    public static void main(String[] args) {
        while (true) {
            reapCompletedJobs();           // Reap before showing prompt

            System.out.print("$ ");
            System.out.flush();

            String line;
            try {
                line = readLine();
            } catch (Exception e) {
                break; // EOF
            }

            if (line == null || line.trim().isEmpty()) {
                continue;
            }

            String trimmed = line.trim();
            boolean isBackground = trimmed.endsWith("&");
            if (isBackground) {
                trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
            }

            String[] tokens = trimmed.split("\\s+");
            if (tokens.length == 0) continue;

            String cmd = tokens[0];
            String[] arguments = Arrays.copyOfRange(tokens, 1, tokens.length);
            String fullCommand = String.join(" ", tokens) + (isBackground ? " &" : "");

            try {
                switch (cmd) {
                    case "exit":
                        handleExit(arguments);
                        break;

                    case "echo":
                        System.out.println(String.join(" ", arguments));
                        break;

                    case "type":
                        handleType(arguments);
                        break;

                    case "jobs":
                        handleJobs();
                        break;

                    default:
                        executeCommand(cmd, arguments, fullCommand, isBackground);
                        break;
                }
            } catch (Exception e) {
                System.err.println("Error: " + e.getMessage());
            }
        }
    }

    private static String readLine() {
        if (System.console() != null) {
            return System.console().readLine();
        } else {
            return new Scanner(System.in).nextLine();
        }
    }

    private static void handleExit(String[] args) {
        int code = args.length > 0 ? Integer.parseInt(args[0]) : 0;
        System.exit(code);
    }

    private static void handleType(String[] args) {
        for (String arg : args) {
            if (isBuiltin(arg)) {
                System.out.println(arg + " is a shell builtin");
            } else {
                findExecutableInPath(arg).ifPresentOrElse(
                    path -> System.out.println(arg + " is " + path),
                    () -> System.out.println(arg + ": not found")
                );
            }
        }
    }

    private static boolean isBuiltin(String cmd) {
        return switch (cmd) {
            case "exit", "echo", "type", "jobs" -> true;
            default -> false;
        };
    }

    private static Optional<String> findExecutableInPath(String cmd) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) return Optional.empty();

        return Arrays.stream(pathEnv.split(":"))
                .map(dir -> Paths.get(dir, cmd))
                .filter(p -> Files.exists(p) && Files.isExecutable(p) && !Files.isDirectory(p))
                .map(Path::toString)
                .findFirst();
    }

    private static void executeCommand(String cmd, String[] args, String fullCommand, boolean isBackground) throws IOException {
        Optional<String> execPath = findExecutableInPath(cmd);
        if (execPath.isEmpty()) {
            System.out.println(cmd + ": command not found");
            return;
        }

        ProcessBuilder pb = new ProcessBuilder();
        List<String> commandList = new ArrayList<>();
        commandList.add(execPath.get());
        commandList.addAll(Arrays.asList(args));
        pb.command(commandList);

        Process process = pb.start();

        if (isBackground) {
            Job job = new Job(nextJobId++, process, fullCommand, true);
            jobs.add(job);
            System.out.println("[" + job.jobId + "] " + job.pid);
        } else {
            // Foreground: wait for completion
            try {
                process.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void handleJobs() {
        reapCompletedJobs();

        for (Job job : jobs) {
            String status = isProcessDone(job.process) ? "Done" : "Running";
            String displayCmd = job.command;
            if (status.equals("Running")) {
                displayCmd += " &";   // Only Running shows trailing &
            }
            System.out.println("[" + job.jobId + "]+  " + status + "                    " + displayCmd);
        }
    }

    private static void reapCompletedJobs() {
        Iterator<Job> iterator = jobs.iterator();
        while (iterator.hasNext()) {
            Job job = iterator.next();
            if (isProcessDone(job.process)) {
                // For this stage: show Done only when 'jobs' is called
                // But we remove it after showing once
                iterator.remove();
            }
        }
    }

    private static boolean isProcessDone(Process p) {
        try {
            p.exitValue();   // Throws IllegalThreadStateException if still running
            return true;
        } catch (IllegalThreadStateException e) {
            return false;
        }
    }
}