import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Scanner;

public class Main {
    private static Path currentWorkingDirectory = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();

    public static void main(String[] args) throws Exception {
        Scanner sc = new Scanner(System.in);
        while (true) {
            System.out.print("$ ");
            System.out.flush();
            if (!sc.hasNextLine()) {
                break;
            }
            String input = sc.nextLine().trim();

            if (input.isEmpty()) {
                continue;
            }

            if (input.equals("exit")) {
                break;
            } else if (input.startsWith("echo ")) {
                System.out.println(input.substring(5));
            } else if (input.equals("pwd")) {
                System.out.println(currentWorkingDirectory.toString());
            } else if (input.startsWith("cd ")) {
                String originalTarget = input.substring(3).trim();
                String targetDir = originalTarget;
                
                // Handle the tilde (~) expansion securely
                String homeEnv = System.getenv("HOME");
                if (homeEnv == null) {
                    homeEnv = System.getProperty("user.home"); // Fallback safety
                }

                if (targetDir.equals("~")) {
                    targetDir = homeEnv;
                } else if (targetDir.startsWith("~/")) {
                    targetDir = homeEnv + targetDir.substring(1);
                }

                Path targetPath = Paths.get(targetDir);
                Path resolvedPath;
                
                if (targetPath.isAbsolute()) {
                    resolvedPath = targetPath.normalize();
                } else {
                    resolvedPath = currentWorkingDirectory.resolve(targetPath).normalize();
                }

                File dir = resolvedPath.toFile();

                if (dir.exists() && dir.isDirectory()) {
                    currentWorkingDirectory = resolvedPath;
                    System.setProperty("user.dir", currentWorkingDirectory.toString());
                } else {
                    // Always report back the original input string given by the user
                    System.out.println("cd: " + originalTarget + ": No such file or directory");
                }
            } else if (input.startsWith("type ")) {
                String cmd = input.substring(5).trim();
                if (cmd.equals("echo") || cmd.equals("type") || cmd.equals("exit") || cmd.equals("pwd") || cmd.equals("cd")) {
                    System.out.println(cmd + " is a shell builtin");
                } else {
                    String foundPath = findExecutable(cmd);
                    if (foundPath != null) {
                        System.out.println(cmd + " is " + foundPath);
                    } else {
                        System.out.println(cmd + ": not found");
                    }
                }
            } else {
                String[] parts = input.split("\\s+");
                String cmd = parts[0];
                String executablePath = findExecutable(cmd);

                if (executablePath != null) {
                    ProcessBuilder pb = new ProcessBuilder(parts);
                    pb.directory(currentWorkingDirectory.toFile());
                    pb.inheritIO();
                    Process process = pb.start();
                    process.waitFor();
                } else {
                    System.out.println(input + ": command not found");
                }
            }
        }
    }

    private static String findExecutable(String cmd) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(File.pathSeparator)) {
                Path fullPath = Paths.get(dir, cmd);
                if (Files.isExecutable(fullPath)) {
                    return fullPath.toString();
                }
            }
        }
        return null;
    }
}