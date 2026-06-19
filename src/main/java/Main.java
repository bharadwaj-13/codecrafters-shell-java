import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Scanner;
import java.util.ArrayList;
import java.util.List;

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
            String input = sc.nextLine();

            // Parse the command line into arguments handling single and double quotes
            List<String> argsList = parseArguments(input);
            if (argsList.isEmpty()) {
                continue;
            }

            String cmd = argsList.get(0);

            if (cmd.equals("exit")) {
                break;
            } else if (cmd.equals("echo")) {
                // Print all parsed arguments separated by a single space
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i < argsList.size(); i++) {
                    sb.append(argsList.get(i));
                    if (i < argsList.size() - 1) {
                        sb.append(" ");
                    }
                }
                System.out.println(sb.toString());
            } else if (cmd.equals("pwd")) {
                System.out.println(currentWorkingDirectory.toString());
            } else if (cmd.equals("cd")) {
                String originalTarget = argsList.size() > 1 ? argsList.get(1) : "";
                String targetDir = originalTarget;
                
                String homeEnv = System.getenv("HOME");
                if (homeEnv == null) {
                    homeEnv = System.getProperty("user.home");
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
                    System.out.println("cd: " + originalTarget + ": No such file or directory");
                }
            } else if (cmd.equals("type")) {
                String typeCmd = argsList.size() > 1 ? argsList.get(1) : "";
                if (typeCmd.equals("echo") || typeCmd.equals("type") || typeCmd.equals("exit") || typeCmd.equals("pwd") || typeCmd.equals("cd")) {
                    System.out.println(typeCmd + " is a shell builtin");
                } else {
                    String foundPath = findExecutable(typeCmd);
                    if (foundPath != null) {
                        System.out.println(typeCmd + " is " + foundPath);
                    } else {
                        System.out.println(typeCmd + ": not found");
                    }
                }
            } else {
                String executablePath = findExecutable(cmd);

                if (executablePath != null) {
                    ProcessBuilder pb = new ProcessBuilder(argsList);
                    pb.directory(currentWorkingDirectory.toFile());
                    pb.inheritIO();
                    Process process = pb.start();
                    process.waitFor();
                } else {
                    System.out.println(cmd + ": command not found");
                }
            }
        }
    }

    /**
     * Parses the command line string into separate arguments.
     * Handles single quotes (''), double quotes (""), and non-quoted text blocks.
     */
    private static List<String> parseArguments(String input) {
    List<String> tokens = new ArrayList<>();
    StringBuilder current = new StringBuilder();

    boolean inSingleQuotes = false;
    boolean inDoubleQuotes = false;

    for (int i = 0; i < input.length(); i++) {
        char c = input.charAt(i);

        // Backslashes inside single quotes are literal
        if (inSingleQuotes) {
            if (c == '\'') {
                inSingleQuotes = false;
            } else {
                current.append(c);
            }
            continue;
        }

        // Inside double quotes
        if (inDoubleQuotes) {
            if (c == '\\') {
                if (i + 1 < input.length()) {
                    char next = input.charAt(i + 1);

                    // Only these are escaped in double quotes
                    if (next == '\\'
                            || next == '"'
                            || next == '$'
                            || next == '`') {
                        current.append(next);
                        i++;
                    } else {
                        current.append('\\');
                    }
                } else {
                    current.append('\\');
                }
            } else if (c == '"') {
                inDoubleQuotes = false;
            } else {
                current.append(c);
            }
            continue;
        }

        // Outside quotes
        if (c == '\\') {
            if (i + 1 < input.length()) {
                current.append(input.charAt(i + 1));
                i++;
            }
            continue;
        }

        if (c == '\'') {
            inSingleQuotes = true;
            continue;
        }

        if (c == '"') {
            inDoubleQuotes = true;
            continue;
        }

        if (Character.isWhitespace(c)) {
            if (current.length() > 0) {
                tokens.add(current.toString());
                current.setLength(0);
            }
            continue;
        }

        current.append(c);
    }

    if (current.length() > 0) {
        tokens.add(current.toString());
    }

    return tokens;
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