import java.util.*;
import java.io.*;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        Set<String> builtins = Set.of("echo", "exit", "type");

        while (true) {
            System.out.print("$ ");
            String input = scanner.nextLine();

            if (input.equals("exit")) {
                break;
            }

            String[] parts = input.trim().split(" ");
            String command = parts[0];

            // --------------------
            // BUILTIN: echo
            // --------------------
            if (command.equals("echo")) {
                if (parts.length > 1) {
                    System.out.println(String.join(" ", Arrays.copyOfRange(parts, 1, parts.length)));
                } else {
                    System.out.println();
                }
            }

            // --------------------
            // BUILTIN: type
            // --------------------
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

            // --------------------
            // EXTERNAL PROGRAM EXECUTION
            // --------------------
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
                cmd.add(executable.getAbsolutePath());

                for (int i = 1; i < parts.length; i++) {
                    cmd.add(parts[i]);
                }

                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.inheritIO(); // IMPORTANT: show program output

                Process process = pb.start();
                process.waitFor();
            }
        }
    }
}