import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Scanner;
import java.util.ArrayList;
import java.util.List;

public class Main {
    private static Path currentWorkingDirectory =
            Paths.get(System.getProperty("user.dir"))
                    .toAbsolutePath()
                    .normalize();

    public static void main(String[] args) throws Exception {
        Scanner sc = new Scanner(System.in);

        while (true) {
            System.out.print("$ ");
            System.out.flush();

            if (!sc.hasNextLine()) {
                break;
            }

            String input = sc.nextLine();

            List<String> argsList = parseArguments(input);

            if (argsList.isEmpty()) {
                continue;
            }

            // Handle > and 1>
            String outputFile = null;
String errorFile = null;

for (int i = 0; i < argsList.size(); i++) {
    String s = argsList.get(i);

    if (s.equals(">") || s.equals("1>")) {
        if (i + 1 < argsList.size()) {
            outputFile = argsList.get(i + 1);
            argsList =
                    new ArrayList<>(
                            argsList.subList(0, i));
        }
        break;
    }

    if (s.equals("2>")) {
        if (i + 1 < argsList.size()) {
            errorFile = argsList.get(i + 1);
            argsList =
                    new ArrayList<>(
                            argsList.subList(0, i));
        }
        break;
    }
}

            if (argsList.isEmpty()) {
                continue;
            }

            String cmd = argsList.get(0);

            // exit
            if (cmd.equals("exit")) {
                break;
            }

            // echo
            else if (cmd.equals("echo")) {
                StringBuilder sb = new StringBuilder();

                for (int i = 1; i < argsList.size(); i++) {
                    if (i > 1) {
                        sb.append(" ");
                    }
                    sb.append(argsList.get(i));
                }

                writeOutput(
                        sb.toString(),
                        outputFile
                );
            }

            // pwd
            else if (cmd.equals("pwd")) {
                writeOutput(
                        currentWorkingDirectory.toString(),
                        outputFile
                );
            }

            // cd
            else if (cmd.equals("cd")) {
                String originalTarget =
                        argsList.size() > 1
                                ? argsList.get(1)
                                : "";

                String targetDir = originalTarget;

                String homeEnv = System.getenv("HOME");
                if (homeEnv == null) {
                    homeEnv =
                            System.getProperty("user.home");
                }

                if (targetDir.equals("~")) {
                    targetDir = homeEnv;
                } else if (targetDir.startsWith("~/")) {
                    targetDir =
                            homeEnv + targetDir.substring(1);
                }

                Path targetPath = Paths.get(targetDir);
                Path resolvedPath;

                if (targetPath.isAbsolute()) {
                    resolvedPath =
                            targetPath.normalize();
                } else {
                    resolvedPath =
                            currentWorkingDirectory
                                    .resolve(targetPath)
                                    .normalize();
                }

                File dir = resolvedPath.toFile();

                if (dir.exists() && dir.isDirectory()) {
                    currentWorkingDirectory =
                            resolvedPath;
                    System.setProperty(
                            "user.dir",
                            currentWorkingDirectory.toString()
                    );
                } else {
                    writeError(
        "cd: "
                + originalTarget
                + ": No such file or directory",
        errorFile
);
                }
            }

            // type
            else if (cmd.equals("type")) {
                String typeCmd =
                        argsList.size() > 1
                                ? argsList.get(1)
                                : "";

                String result;

                if (typeCmd.equals("echo")
                        || typeCmd.equals("type")
                        || typeCmd.equals("exit")
                        || typeCmd.equals("pwd")
                        || typeCmd.equals("cd")) {

                    result =
                            typeCmd
                                    + " is a shell builtin";
                } else {
                    String foundPath =
                            findExecutable(typeCmd);

                    if (foundPath != null) {
                        result =
                                typeCmd
                                        + " is "
                                        + foundPath;
                    } else {
                        result =
                                typeCmd
                                        + ": not found";
                    }
                }

                writeOutput(result, outputFile);
            }

            // external commands
            else {
    String executablePath =
            findExecutable(cmd);

    if (executablePath != null) {
        ProcessBuilder pb =
                new ProcessBuilder(argsList);

        pb.directory(
                currentWorkingDirectory.toFile()
        );

        if (outputFile != null) {
            pb.redirectOutput(
                    new File(outputFile)
            );
        } else {
            pb.redirectOutput(
                    ProcessBuilder.Redirect.INHERIT
            );
        }

        if (errorFile != null) {
            pb.redirectError(
                    new File(errorFile)
            );
        } else {
            pb.redirectError(
                    ProcessBuilder.Redirect.INHERIT
            );
        }

        Process process = pb.start();
        process.waitFor();
    } else {
        writeError(
                cmd + ": command not found",
                errorFile
        );
    }
}
        }
    }

    private static void writeOutput(
            String text,
            String outputFile
    ) throws Exception {

        if (outputFile == null) {
            System.out.println(text);
        } else {
            Files.writeString(
                    Paths.get(outputFile),
                    text + System.lineSeparator()
            );
        }
    }

    private static List<String> parseArguments(
            String input
    ) {
        List<String> tokens =
                new ArrayList<>();
        StringBuilder current =
                new StringBuilder();

        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            // Inside single quotes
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
                        char next =
                                input.charAt(i + 1);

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
                    current.append(
                            input.charAt(i + 1)
                    );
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
                    tokens.add(
                            current.toString()
                    );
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

    private static String findExecutable(
            String cmd
    ) {
        String pathEnv =
                System.getenv("PATH");

        if (pathEnv == null) {
            return null;
        }

        for (String dir :
                pathEnv.split(File.pathSeparator)) {

            Path fullPath =
                    Paths.get(dir, cmd);

            if (Files.isExecutable(fullPath)) {
                return fullPath.toString();
            }
        }

        return null;
    }

    private static void writeError(
        String text,
        String errorFile
) throws Exception {

    if (errorFile == null) {
        System.err.println(text);
    } else {
        Files.writeString(
                Paths.get(errorFile),
                text + System.lineSeparator()
        );
    }
}
}