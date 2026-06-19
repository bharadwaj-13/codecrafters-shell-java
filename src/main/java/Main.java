import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

public class Main {

    public static List<String> tokenize(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;

        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);

            if (ch == '\\' && !inSingleQuote && !inDoubleQuote) {
                if (i + 1 < input.length()) {
                    current.append(input.charAt(i + 1));
                    i++;
                }
            } else if (ch == '\\' && inDoubleQuote) {
                if (i + 1 < input.length()) {
                    char next = input.charAt(i + 1);
                    if (next == '"' || next == '\\') {
                        current.append(next);
                        i++;
                    } else {
                        current.append('\\');
                        current.append(next);
                        i++;
                    }
                } else {
                    current.append('\\');
                }
            } else if (ch == '\'' && !inDoubleQuote) {
                inSingleQuote = !inSingleQuote;
            } else if (ch == '"' && !inSingleQuote) {
                inDoubleQuote = !inDoubleQuote;
            } else if (Character.isWhitespace(ch) && !inSingleQuote && !inDoubleQuote) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(ch);
            }
        }

        if (current.length() > 0) {
            tokens.add(current.toString());
        }

        return tokens;
    }

    public static void writeToFile(String file, String text, boolean append) throws Exception {
        try (PrintStream ps = new PrintStream(new FileOutputStream(file, append))) {
            ps.print(text);
        }
    }

    public static void main(String[] args) throws Exception {
        Scanner sc = new Scanner(System.in);
        Path currentDir = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();

        while (true) {
            System.out.print("$ ");
            String command = sc.nextLine();

            List<String> parts = tokenize(command);
            if (parts.isEmpty()) {
                continue;
            }

            boolean runInBackground = false;
            if (parts.get(parts.size() - 1).equals("&")) {
                runInBackground = true;
                parts.remove(parts.size() - 1);
            }

            String stdoutFile = null;
            boolean stdoutAppend = false;

            String stderrFile = null;
            boolean stderrAppend = false;

            List<String> cmdParts = new ArrayList<>();

            for (int i = 0; i < parts.size(); i++) {
                String token = parts.get(i);

                if (token.equals(">") || token.equals("1>")) {
                    if (i + 1 < parts.size()) {
                        stdoutFile = parts.get(i + 1);
                        stdoutAppend = false;
                    }
                    i++;
                } else if (token.equals(">>") || token.equals("1>>")) {
                    if (i + 1 < parts.size()) {
                        stdoutFile = parts.get(i + 1);
                        stdoutAppend = true;
                    }
                    i++;
                } else if (token.equals("2>")) {
                    if (i + 1 < parts.size()) {
                        stderrFile = parts.get(i + 1);
                        stderrAppend = false;
                    }
                    i++;
                } else if (token.equals("2>>")) {
                    if (i + 1 < parts.size()) {
                        stderrFile = parts.get(i + 1);
                        stderrAppend = true;
                    }
                    i++;
                } else {
                    cmdParts.add(token);
                }
            }

            if (cmdParts.isEmpty()) {
                continue;
            }

            String first = cmdParts.get(0);

            if (first.equals("exit")) {
                break;

            } else if (first.equals("echo")) {
                StringBuilder output = new StringBuilder();
                for (int i = 1; i < cmdParts.size(); i++) {
                    if (i > 1) {
                        output.append(" ");
                    }
                    output.append(cmdParts.get(i));
                }
                output.append("\n");

                if (stdoutFile != null) {
                    writeToFile(stdoutFile, output.toString(), stdoutAppend);
                } else {
                    System.out.print(output.toString());
                }

                if (stderrFile != null) {
                    writeToFile(stderrFile, "", stderrAppend);
                }

            } else if (first.equals("pwd")) {
                String output = currentDir.toString() + "\n";

                if (stdoutFile != null) {
                    writeToFile(stdoutFile, output, stdoutAppend);
                } else {
                    System.out.print(output);
                }

                if (stderrFile != null) {
                    writeToFile(stderrFile, "", stderrAppend);
                }

            } else if (first.equals("cd")) {
                if (cmdParts.size() > 1) {
                    String arg = cmdParts.get(1);
                    Path target;

                    if (arg.equals("~")) {
                        String home = System.getenv("HOME");
                        if (home == null || home.isEmpty()) {
                            continue;
                        }
                        target = Paths.get(home).toAbsolutePath().normalize();
                    } else {
                        target = currentDir.resolve(arg).normalize();
                    }

                    if (Files.exists(target) && Files.isDirectory(target)) {
                        currentDir = target;
                        if (stderrFile != null) {
                            writeToFile(stderrFile, "", stderrAppend);
                        }
                    } else {
                        String err = "cd: " + arg + ": No such file or directory\n";
                        if (stderrFile != null) {
                            writeToFile(stderrFile, err, stderrAppend);
                        } else {
                            System.out.print(err);
                        }
                    }
                } else {
                    if (stderrFile != null) {
                        writeToFile(stderrFile, "", stderrAppend);
                    }
                }

            } else if (first.equals("jobs")) {
                if (stderrFile != null) {
                    writeToFile(stderrFile, "", stderrAppend);
                }

            } else if (first.equals("type")) {
                String output = "";

                if (cmdParts.size() > 1) {
                    String cmd = cmdParts.get(1);

                    if (cmd.equals("type")
                            || cmd.equals("echo")
                            || cmd.equals("exit")
                            || cmd.equals("pwd")
                            || cmd.equals("cd")
                            || cmd.equals("jobs")) {
                        output = cmd + " is a shell builtin\n";
                    } else {
                        String pathEnv = System.getenv("PATH");
                        output = cmd + ": not found\n";

                        if (pathEnv != null && !pathEnv.isEmpty()) {
                            String[] dirs = pathEnv.split(File.pathSeparator);
                            for (String dir : dirs) {
                                Path fullPath = Paths.get(dir, cmd);
                                if (Files.isExecutable(fullPath) && !Files.isDirectory(fullPath)) {
                                    output = cmd + " is " + fullPath + "\n";
                                    break;
                                }
                            }
                        }
                    }
                } else {
                    output = "\n";
                }

                if (stdoutFile != null) {
                    writeToFile(stdoutFile, output, stdoutAppend);
                } else {
                    System.out.print(output);
                }

                if (stderrFile != null) {
                    writeToFile(stderrFile, "", stderrAppend);
                }

            } else {
                String cmd = cmdParts.get(0);
                String pathEnv = System.getenv("PATH");

                if (pathEnv == null || pathEnv.isEmpty()) {
                    String err = command + ": command not found\n";
                    if (stderrFile != null) {
                        writeToFile(stderrFile, err, stderrAppend);
                    } else {
                        System.out.print(err);
                    }
                    continue;
                }

                String[] dirs = pathEnv.split(File.pathSeparator);
                Path executablePath = null;

                for (String dir : dirs) {
                    Path fullPath = Paths.get(dir, cmd);
                    if (Files.isExecutable(fullPath) && !Files.isDirectory(fullPath)) {
                        executablePath = fullPath;
                        break;
                    }
                }

                if (executablePath == null) {
                    String err = command + ": command not found\n";
                    if (stderrFile != null) {
                        writeToFile(stderrFile, err, stderrAppend);
                    } else {
                        System.out.print(err);
                    }
                    continue;
                }

                List<String> processCommand = new ArrayList<>();
                processCommand.add("/bin/sh");
                processCommand.add("-c");
                processCommand.add("exec \"$0\" \"$@\"");
                processCommand.add(cmd);

                for (int i = 1; i < cmdParts.size(); i++) {
                    processCommand.add(cmdParts.get(i));
                }

                ProcessBuilder pb = new ProcessBuilder(processCommand);
                pb.directory(currentDir.toFile());

                pb.environment()
                        .put(
                                "PATH",
                                executablePath.getParent().toString()
                                        + File.pathSeparator
                                        + pb.environment().getOrDefault("PATH", ""));

                if (stdoutFile != null) {
                    if (stdoutAppend) {
                        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(stdoutFile)));
                    } else {
                        pb.redirectOutput(new File(stdoutFile));
                    }
                } else {
                    pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                }

                if (stderrFile != null) {
                    if (stderrAppend) {
                        pb.redirectError(ProcessBuilder.Redirect.appendTo(new File(stderrFile)));
                    } else {
                        pb.redirectError(new File(stderrFile));
                    }
                } else {
                    pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                }

                Process process = pb.start();

                if (runInBackground) {
                    System.out.println("[1] " + process.pid());
                } else {
                    process.waitFor();
                }
            }
        }
    }
}