import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Optional;

public class Main {

    public static void main(String[] args) {
        while (true) {
            System.out.print("$ ");
            System.out.flush();

            String line;
            try {
                line = System.console() != null 
                    ? System.console().readLine() 
                    : new java.util.Scanner(System.in).nextLine();
            } catch (Exception e) {
                break; // EOF
            }

            if (line == null || line.trim().isEmpty()) {
                continue;
            }

            String[] tokens = line.trim().split("\\s+");
            String cmd = tokens[0];
            String[] arguments = Arrays.copyOfRange(tokens, 1, tokens.length);

            try {
                switch (cmd) {
                    case "exit":
                        if (arguments.length > 0) {
                            System.exit(Integer.parseInt(arguments[0]));
                        } else {
                            System.exit(0);
                        }
                        break;

                    case "echo":
                        System.out.println(String.join(" ", arguments));
                        break;

                    case "type":
                        handleType(arguments);
                        break;

                    default:
                        // For now: command not found (later stages will exec)
                        System.out.println(cmd + ": command not found");
                        break;
                }
            } catch (Exception e) {
                System.out.println("Error: " + e.getMessage());
            }
        }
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
            case "exit", "echo", "type", "pwd", "cd" -> true;
            default -> false;
        };
    }

    private static Optional<String> findExecutableInPath(String cmd) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isEmpty()) {
            return Optional.empty();
        }

        return Arrays.stream(pathEnv.split(":"))
                .map(dir -> Paths.get(dir, cmd))
                .filter(path -> Files.exists(path) && Files.isExecutable(path) && !Files.isDirectory(path))
                .map(Path::toString)
                .findFirst();
    }
}