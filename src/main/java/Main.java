import java.util.*;
import java.io.File;

public class Main {
    public static void main(String[] args) {
        Scanner scanner = new Scanner(System.in);

        Set<String> builtins = Set.of("echo", "exit", "type");

        while (true) {
            System.out.print("$ ");
            String input = scanner.nextLine();

            if (input.equals("exit")) {
                break;
            }

            String[] parts = input.split(" ", 2);
            String command = parts[0];

            // echo
            if (command.equals("echo")) {
                if (parts.length > 1) {
                    System.out.println(parts[1]);
                } else {
                    System.out.println();
                }
            }

            // type
            else if (command.equals("type")) {
                if (parts.length < 2) continue;

                String target = parts[1];

                // 1. builtin check
                if (builtins.contains(target)) {
                    System.out.println(target + " is a shell builtin");
                    continue;
                }

                // 2. PATH search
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

            // unknown command
            else {
                System.out.println(command + ": not found");
            }
        }
    }
}