import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public class Shell {

    private static final Set<String> BUILTINS = Set.of("echo", "exit", "type", "pwd", "cd", "jobs");

    private Path currentDirectory = Paths.get("").toAbsolutePath();

    public void run(String line) throws IOException, InterruptedException {

        if (line == null || line.trim().isEmpty()) {
            return;
        }

        List<String> args = parseArguments(line);

        int redirectIndex = -1;
        int errorRedirectIndex = -1;

        for (int i = 0; i < args.size(); i++) {

            if (args.get(i).equals(">")
                    || args.get(i).equals("1>")
                    || args.get(i).equals(">>")
                    || args.get(i).equals("1>>")) {

                redirectIndex = i;
            }

            if (args.get(i).equals("2>") || args.get(i).equals("2>>")) {
                errorRedirectIndex = i;
            }
        }
        boolean appendOutput = false;

        if (redirectIndex != -1) {
            appendOutput =
                    args.get(redirectIndex).equals(">>") || args.get(redirectIndex).equals("1>>");
        }

        boolean appendError = false;

        if (errorRedirectIndex != -1) {
            appendError = args.get(errorRedirectIndex).equals("2>>");
        }

        if (args.isEmpty()) {
            return;
        }

        String command = args.get(0);

        switch (command) {
            case "exit" -> {
                int status = 0;

                if (args.size() > 1) {
                    status = Integer.parseInt(args.get(1));
                }

                System.exit(status);
            }

            case "echo" -> {
                int endIndex = args.size();

                if (redirectIndex != -1) {
                    endIndex = Math.min(endIndex, redirectIndex);
                }

                if (errorRedirectIndex != -1) {
                    endIndex = Math.min(endIndex, errorRedirectIndex);
                }

                String output = String.join(" ", args.subList(1, endIndex));
                if (errorRedirectIndex != -1) {

                    if (appendError) {

                        Files.writeString(
                                Paths.get(args.get(errorRedirectIndex + 1)),
                                "",
                                java.nio.file.StandardOpenOption.CREATE,
                                java.nio.file.StandardOpenOption.APPEND);

                    } else {

                        Files.writeString(Paths.get(args.get(errorRedirectIndex + 1)), "");
                    }
                }
                if (redirectIndex != -1) {
                    if (appendOutput) {

                        Files.writeString(
                                Paths.get(args.get(redirectIndex + 1)),
                                output + System.lineSeparator(),
                                java.nio.file.StandardOpenOption.CREATE,
                                java.nio.file.StandardOpenOption.APPEND);

                    } else {

                        Files.writeString(
                                Paths.get(args.get(redirectIndex + 1)),
                                output + System.lineSeparator());
                    }
                } else {
                    System.out.println(output);
                }
            }

            case "type" -> {
                if (redirectIndex != -1) {

                    String name = args.get(1);
                    String output;

                    if (BUILTINS.contains(name)) {
                        output = name + " is a shell builtin";
                    } else {
                        Optional<Path> executable = resolveCommand(name);

                        if (executable.isPresent()) {
                            output = name + " is " + executable.get().toAbsolutePath();
                        } else {
                            output = name + ": not found";
                        }
                    }

                    Files.writeString(
                            Paths.get(args.get(redirectIndex + 1)),
                            output + System.lineSeparator());

                } else {
                    handleType(args);
                }
            }

            case "pwd" -> {
                String output = currentDirectory.toString();

                if (redirectIndex != -1) {
                    Files.writeString(
                            Paths.get(args.get(redirectIndex + 1)),
                            output + System.lineSeparator());
                } else {
                    System.out.println(output);
                }
            }

            case "cd" -> handleCd(args);

            case "jobs" -> {}

            default -> {
                if (resolveCommand(command).isPresent()) {
                    runExternal(args, redirectIndex, errorRedirectIndex, appendOutput, appendError);
                } else {
                    System.out.println(command + ": command not found");
                }
            }
        }
    }

    private List<String> parseArguments(String line) {

        List<String> args = new ArrayList<>();

        StringBuilder current = new StringBuilder();

        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);

            if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                continue;
            }

            if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                continue;
            }

            if (c == '\\' && inDoubleQuotes) {
                if (i + 1 < line.length()) {
                    char next = line.charAt(i + 1);

                    if (next == '"' || next == '\\') {
                        current.append(next);
                        i++;
                        continue;
                    }

                    current.append('\\');
                    continue;
                }
            }

            if (c == '\\' && !inSingleQuotes && !inDoubleQuotes) {
                if (i + 1 < line.length()) {
                    current.append(line.charAt(i + 1));
                    i++;
                }
                continue;
            }

            if (Character.isWhitespace(c) && !inSingleQuotes && !inDoubleQuotes) {

                if (current.length() > 0) {
                    args.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }

        if (current.length() > 0) {
            args.add(current.toString());
        }

        return args;
    }

    private void handleType(List<String> args) {

        if (args.size() < 2) {
            return;
        }

        String name = args.get(1);

        if (BUILTINS.contains(name)) {
            System.out.println(name + " is a shell builtin");
            return;
        }

        Optional<Path> executable = resolveCommand(name);

        if (executable.isPresent()) {
            System.out.println(name + " is " + executable.get().toAbsolutePath());
        } else {
            System.out.println(name + ": not found");
        }
    }

    private void handleCd(List<String> args) throws IOException {

        String target;

        if (args.size() < 2) {
            target = System.getenv("HOME");
        } else {
            target = args.get(1);

            if (target.equals("~")) {
                target = System.getenv("HOME");
            }
        }

        Path next;

        if (Paths.get(target).isAbsolute()) {
            next = Paths.get(target).normalize();
        } else {
            next = currentDirectory.resolve(target).normalize();
        }

        if (Files.isDirectory(next)) {
            currentDirectory = next.toRealPath();
        } else {
            System.out.println("cd: " + target + ": No such file or directory");
        }
    }

    private Optional<Path> resolveCommand(String command) {

        Path direct = Paths.get(command);

        if (direct.isAbsolute() && Files.isExecutable(direct)) {
            return Optional.of(direct);
        }

        return findExecutable(command);
    }

    private Optional<Path> findExecutable(String command) {

        String pathEnv = System.getenv("PATH");

        if (pathEnv == null) {
            return Optional.empty();
        }

        return Arrays.stream(pathEnv.split(":"))
                .map(Paths::get)
                .map(dir -> dir.resolve(command))
                .filter(Files::exists)
                .filter(Files::isExecutable)
                .findFirst();
    }

    private void runExternal(
            List<String> args,
            int redirectIndex,
            int errorRedirectIndex,
            boolean appendOutput,
            boolean appendError)
            throws IOException, InterruptedException {

        int cutIndex = args.size();

        if (redirectIndex != -1) {
            cutIndex = Math.min(cutIndex, redirectIndex);
        }

        if (errorRedirectIndex != -1) {
            cutIndex = Math.min(cutIndex, errorRedirectIndex);
        }

        List<String> commandArgs = args.subList(0, cutIndex);

        ProcessBuilder builder = new ProcessBuilder(commandArgs);

        builder.directory(currentDirectory.toFile());

        if (redirectIndex != -1) {

            if (appendOutput) {

                builder.redirectOutput(
                        ProcessBuilder.Redirect.appendTo(new File(args.get(redirectIndex + 1))));

            } else {

                builder.redirectOutput(new File(args.get(redirectIndex + 1)));
            }
        }

        if (redirectIndex == -1) {
            builder.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        }

        if (errorRedirectIndex != -1) {

            if (appendError) {

                builder.redirectError(
                        ProcessBuilder.Redirect.appendTo(
                                new File(args.get(errorRedirectIndex + 1))));

            } else {

                builder.redirectError(new File(args.get(errorRedirectIndex + 1)));
            }

        } else {

            builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        }
        Process process = builder.start();
        process.waitFor();
    }
}