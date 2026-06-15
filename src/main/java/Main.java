import java.util.*;
import java.io.*;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        Set<String> builtins = Set.of("echo", "exit", "type", "pwd", "cd");

        while (true) {
            System.out.print("$ ");
            String input = scanner.nextLine().trim();

            if (input.isEmpty()) continue;

            if (input.equals("exit")) {
                break;
            }

            String[] parts = input.split(" ");
            String command = parts[0];

            // ---------------- echo ----------------
            if (command.equals("echo")) {
                if (parts.length > 1) {
                    System.out.println(String.join(" ",
                            Arrays.copyOfRange(parts, 1, parts.length)));
                } else {
                    System.out.println();
                }
            }

            // ---------------- type ----------------
            else if (command.equals("type")) {
                if (parts.length < 2) continue;

                String target = parts[1];

                if (builtins.contains(target)) {
                    System.out.println(target + " is a shell builtin");
                    continue;
                }

                String pathEnv = System.getenv("PATH");
                String[] paths = pathEnv.split(":");

                boolean found = false;

                for (String dir : paths) {
                    File file = new File(dir, target);
                    if (file.exists() && file.canExecute()) {
                        System.out.println(target + " is " + file.getAbsolutePath());
                        found = true;
                        break;
                    }
                }

                if (!found) {
                    System.out.println(target + ": not found");
                }
            }

            // ---------------- pwd ----------------
            else if (command.equals("pwd")) {
                System.out.println(System.getProperty("user.dir"));
            }

            // ---------------- cd (UPDATED) ----------------
            else if (command.equals("cd")) {
                if (parts.length < 2) continue;

                String inputPath = parts[1];
                String currentDir = System.getProperty("user.dir");

                File target = new File(currentDir, inputPath);

                try {
                    String resolvedPath = target.getCanonicalPath();
                    File dir = new File(resolvedPath);

                    if (dir.exists() && dir.isDirectory()) {
                        System.setProperty("user.dir", resolvedPath);
                    } else {
                        System.out.println("cd: " + inputPath + ": No such file or directory");
                    }
                } catch (IOException e) {
                    System.out.println("cd: " + inputPath + ": No such file or directory");
                }
            }

            // ---------------- external commands ----------------
            else {
                String pathEnv = System.getenv("PATH");
                String[] paths = pathEnv.split(":");

                File executable = null;

                for (String dir : paths) {
                    File file = new File(dir, command);
                    if (file.exists() && file.canExecute()) {
                        executable = file;
                        break;
                    }
                }

                if (executable == null) {
                    System.out.println(command + ": not found");
                    continue;
                }

                List<String> cmd = new ArrayList<>();
                cmd.add(command);

                for (int i = 1; i < parts.length; i++) {
                    cmd.add(parts[i]);
                }

                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.inheritIO();

                Process process = pb.start();
                process.waitFor();
            }
        }
    }
}