import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

public class Main {

    static class Job {
        int jobId;
        long pid;
        Process process;
        String command;        // Command without the trailing &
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
            reapCompletedJobs();

            System.out.print("$ ");
            System.out.flush();

            String line;
            try {
                line = readLine();
            } catch (Exception e) {
                break;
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
            
            // Store clean command (without &)
            String cleanCommand = String.join(" ", tokens);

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
                        executeCommand(cmd, arguments, cleanCommand, isBackground);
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
            java.util.Scanner sc = new java.util.Scanner(System.in);
            return sc.hasNextLine() ? sc.nextLine() : null;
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
        if (pathEnv == null || pathEnv.isEmpty()) return Optional.empty();

        return Arrays.stream(pathEnv.split(":"))
                .map(dir -> Paths.get(dir, cmd))
                .filter(p -> Files.exists(p) && Files.isExecutable(p) && !Files.isDirectory(p))
                .map(Path::toString)
                .findFirst();
    }

    private static void executeCommand(String cmd, String[] args, String cleanCommand, boolean isBackground) throws IOException {
        Optional<String> execPathOpt = findExecutableInPath(cmd);
        if (execPathOpt.isEmpty()) {
            System.out.println(cmd + ": command not found");
            return;
        }

        ProcessBuilder pb = new ProcessBuilder();
        List<String> commandList = new ArrayList<>();
        commandList.add(execPathOpt.get());
        commandList.addAll(Arrays.asList(args));
        pb.command(commandList);

        Process process = pb.start();

        if (isBackground) {
            Job job = new Job(nextJobId++, process, cleanCommand, true);
            jobs.add(job);
            System.out.println("[" + job.jobId + "] " + job.pid);
        } else {
            try {
                process.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void handleJobs() {
        reapCompletedJobs();

        for (Job job : new ArrayList<>(jobs)) {   // Copy to avoid modification issues
            boolean done = isProcessDone(job.process);
            String status = done ? "Done" : "Running";
            String display = job.command;
            if (!done) {
                display += " &";
            }
            System.out.println("[" + job.jobId + "]+  " + status + "                    " + display);
        }
    }

    private static void reapCompletedJobs() {
        Iterator<Job> it = jobs.iterator();
        while (it.hasNext()) {
            Job job = it.next();
            if (isProcessDone(job.process)) {
                it.remove();        // Remove after it has been shown as Done
            }
        }
    }

    private static boolean isProcessDone(Process p) {
        try {
            p.exitValue();
            return true;
        } catch (IllegalThreadStateException e) {
            return false;
        }
    }
}