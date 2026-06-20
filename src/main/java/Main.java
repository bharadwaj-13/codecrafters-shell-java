import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.stream.Collectors;

public class Main {

    private static File currentDirectory = new File(System.getProperty("user.dir"));
    private static final List<String> BUILTINS =
            Arrays.asList("cd", "complete", "echo", "exit", "jobs", "pwd", "type");
    private static String originalTerminalSettings = null;

    private static final Map<String, List<String>> customCompletions = new HashMap<>();

    static class BackgroundJob {
        int jobId;
        Process process;
        String rawCommand;

        BackgroundJob(int jobId, Process process, String rawCommand) {
            this.jobId = jobId;
            this.process = process;
            this.rawCommand = rawCommand;
        }
    }

    private static final List<BackgroundJob> activeJobs = new ArrayList<>();

    static class ParsedCommand {
        List<String> tokens;
        String stdoutRedirect;
        String stderrRedirect;
        boolean stdoutAppend;
        boolean stderrAppend;
        boolean isBackground;

        ParsedCommand(
                List<String> tokens,
                String stdoutRedirect,
                String stderrRedirect,
                boolean stdoutAppend,
                boolean stderrAppend,
                boolean isBackground) {
            this.tokens = tokens;
            this.stdoutRedirect = stdoutRedirect;
            this.stderrRedirect = stderrRedirect;
            this.stdoutAppend = stdoutAppend;
            this.stderrAppend = stderrAppend;
            this.isBackground = isBackground;
        }
    }

    private static String findExecutable(String command) {
        if (command.contains(File.separator)) {
            File file = resolveCommandPath(command);
            if (file.exists() && file.isFile() && file.canExecute()) {
                return file.getAbsolutePath();
            }
            return null;
        }

        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) return null;

        String[] dirs = pathEnv.split(File.pathSeparator);
        for (String dir : dirs) {
            File file = new File(dir, command);
            if (file.exists() && file.isFile() && file.canExecute()) {
                return file.getAbsolutePath();
            }
        }
        return null;
    }

    private static List<String> lex(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;
        boolean tokenStarted = false;

        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);

            if (ch == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                tokenStarted = true;
                continue;
            }
            if (ch == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                tokenStarted = true;
                continue;
            }
            if (ch == '\\' && inDoubleQuotes) {
                if (i + 1 < input.length()) {
                    char next = input.charAt(i + 1);
                    if (next == '"' || next == '\\' || next == '$' || next == '`') {
                        current.append(next);
                        i++;
                    } else {
                        current.append('\\').append(next);
                        i++;
                    }
                    tokenStarted = true;
                } else {
                    current.append('\\');
                    tokenStarted = true;
                }
                continue;
            }
            if (ch == '\\' && !inSingleQuotes && !inDoubleQuotes) {
                if (i + 1 < input.length()) {
                    current.append(input.charAt(i + 1));
                    i++;
                    tokenStarted = true;
                }
                continue;
            }
            if (!inSingleQuotes && !inDoubleQuotes) {
                String operator = redirectOperatorAt(input, i);
                if (operator != null) {
                    if (tokenStarted) {
                        tokens.add(current.toString());
                        current.setLength(0);
                        tokenStarted = false;
                    }
                    tokens.add(operator);
                    i += operator.length() - 1;
                    continue;
                }
                if (ch == '&') {
                    if (tokenStarted) {
                        tokens.add(current.toString());
                        current.setLength(0);
                        tokenStarted = false;
                    }
                    tokens.add("&");
                    continue;
                }
            }
            if (Character.isWhitespace(ch) && !inSingleQuotes && !inDoubleQuotes) {
                if (tokenStarted) {
                    tokens.add(current.toString());
                    current.setLength(0);
                    tokenStarted = false;
                }
            } else {
                current.append(ch);
                tokenStarted = true;
            }
        }
        if (tokenStarted) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    private static String redirectOperatorAt(String input, int index) {
        if (input.startsWith("1>>", index) || input.startsWith("2>>", index)) {
            return input.substring(index, index + 3);
        }
        if (input.startsWith(">>", index)
                || input.startsWith("1>", index)
                || input.startsWith("2>", index)) {
            return input.substring(index, index + 2);
        }
        if (input.charAt(index) == '>') {
            return ">";
        }
        return null;
    }

    private static ParsedCommand parseCommand(String input) {
        List<String> tokens = lex(input);
        String stdoutFile = null;
        String stderrFile = null;
        boolean stdoutAppend = false;
        boolean stderrAppend = false;
        boolean isBackground = false;
        List<String> cleaned = new ArrayList<>();

        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (token.equals(">") || token.equals("1>")) {
                if (i + 1 < tokens.size()) {
                    stdoutFile = tokens.get(i + 1);
                    stdoutAppend = false;
                }
                i++;
                continue;
            }
            if (token.equals(">>") || token.equals("1>>")) {
                if (i + 1 < tokens.size()) {
                    stdoutFile = tokens.get(i + 1);
                    stdoutAppend = true;
                }
                i++;
                continue;
            }
            if (token.equals("2>")) {
                if (i + 1 < tokens.size()) {
                    stderrFile = tokens.get(i + 1);
                    stderrAppend = false;
                }
                i++;
                continue;
            }
            if (token.equals("2>>")) {
                if (i + 1 < tokens.size()) {
                    stderrFile = tokens.get(i + 1);
                    stderrAppend = true;
                }
                i++;
                continue;
            }
            cleaned.add(token);
        }

        if (!cleaned.isEmpty() && cleaned.get(cleaned.size() - 1).equals("&")) {
            isBackground = true;
            cleaned.remove(cleaned.size() - 1);
        }

        return new ParsedCommand(
                cleaned, stdoutFile, stderrFile, stdoutAppend, stderrAppend, isBackground);
    }

    private static File resolveCommandPath(String path) {
        if (path.equals("~")) return new File(homeDirectory());
        if (path.startsWith("~/")) return new File(homeDirectory(), path.substring(2));
        File file = new File(path);
        if (file.isAbsolute()) return file;
        return new File(currentDirectory, path);
    }

    private static File resolveFile(String path) {
        File file;
        if (path.startsWith("~/")) {
            file = new File(homeDirectory(), path.substring(2));
        } else if (new File(path).isAbsolute()) {
            file = new File(path);
        } else {
            file = new File(currentDirectory, path);
        }
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        return file;
    }

    private static String homeDirectory() {
        String home = System.getenv("HOME");
        return (home == null || home.isEmpty()) ? System.getProperty("user.home") : home;
    }

    private static List<String> getCompletionCandidates(
            String prefix, boolean isFirstArgument, String activeCommand) {
        TreeSet<String> matches = new TreeSet<>();

        if (!isFirstArgument
                && activeCommand != null
                && customCompletions.containsKey(activeCommand)) {
            for (String word : customCompletions.get(activeCommand)) {
                if (word.startsWith(prefix)) {
                    matches.add(word);
                }
            }
            return new ArrayList<>(matches);
        }

        if (isFirstArgument) {
            for (String builtin : BUILTINS) {
                if (builtin.startsWith(prefix)) {
                    matches.add(builtin);
                }
            }
            String pathEnv = System.getenv("PATH");
            if (pathEnv != null) {
                for (String dir : pathEnv.split(File.pathSeparator)) {
                    File directory = new File(dir);
                    File[] files = directory.listFiles();
                    if (files == null) continue;
                    for (File file : files) {
                        if (file.getName().startsWith(prefix)
                                && file.isFile()
                                && file.canExecute()) {
                            matches.add(file.getName());
                        }
                    }
                }
            }
        }

        File searchDir = currentDirectory;
        String filePrefix = prefix;

        if (prefix.contains("/")) {
            int lastSlash = prefix.lastIndexOf('/');
            String pathPart = prefix.substring(0, lastSlash + 1);
            filePrefix = prefix.substring(lastSlash + 1);
            searchDir = resolveCommandPath(pathPart);
        }

        File[] targetFiles = searchDir.listFiles();
        if (targetFiles != null) {
            for (File f : targetFiles) {
                if (f.getName().startsWith(filePrefix)) {
                    String base =
                            prefix.contains("/")
                                    ? prefix.substring(0, prefix.lastIndexOf('/') + 1)
                                    : "";
                    String candidateName = base + f.getName();
                    if (f.isDirectory()) {
                        matches.add(candidateName + "/");
                    } else {
                        matches.add(candidateName);
                    }
                }
            }
        }
        return new ArrayList<>(matches);
    }

    private static String computeCommonPrefix(List<String> words) {
        if (words.isEmpty()) return "";
        String common = words.get(0);
        for (String word : words) {
            while (!word.startsWith(common)) {
                common = common.substring(0, common.length() - 1);
            }
        }
        return common;
    }

    private static void configureTerminal() {
        try {
            Process getSettings =
                    new ProcessBuilder("stty", "-g")
                            .redirectInput(ProcessBuilder.Redirect.INHERIT)
                            .start();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            getSettings.getInputStream().transferTo(output);
            if (getSettings.waitFor() != 0) return;

            originalTerminalSettings = output.toString().trim();
            if (originalTerminalSettings.isEmpty()) return;

            new ProcessBuilder("stty", "-icanon", "-echo", "min", "1", "time", "0")
                    .redirectInput(ProcessBuilder.Redirect.INHERIT)
                    .start()
                    .waitFor();
            Runtime.getRuntime().addShutdownHook(new Thread(Main::restoreTerminal));
        } catch (IOException | InterruptedException ignored) {
        }
    }

    private static void restoreTerminal() {
        if (originalTerminalSettings == null) return;
        try {
            new ProcessBuilder("stty", originalTerminalSettings)
                    .redirectInput(ProcessBuilder.Redirect.INHERIT)
                    .start()
                    .waitFor();
        } catch (IOException | InterruptedException ignored) {
        }
    }

    private static void writeStdout(String text, String stdoutFile, boolean append)
            throws IOException {
        if (stdoutFile == null) {
            System.out.print(text);
            System.out.flush();
            return;
        }
        StandardOpenOption mode =
                append ? StandardOpenOption.APPEND : StandardOpenOption.TRUNCATE_EXISTING;
        Files.writeString(resolveFile(stdoutFile).toPath(), text, StandardOpenOption.CREATE, mode);
    }

    private static void writeStderr(String text, String stderrFile, boolean append)
            throws IOException {
        if (stderrFile == null) {
            System.err.print(text);
            System.err.flush();
            return;
        }
        StandardOpenOption mode =
                append ? StandardOpenOption.APPEND : StandardOpenOption.TRUNCATE_EXISTING;
        Files.writeString(resolveFile(stderrFile).toPath(), text, StandardOpenOption.CREATE, mode);
    }

    /** Helper to compute next job number based on recycling rules. */
    private static int getNextJobId() {
        if (activeJobs.isEmpty()) {
            return 1; // Reset to 1 if empty
        }
        int max = 0;
        for (BackgroundJob job : activeJobs) {
            if (job.jobId > max) {
                max = job.jobId;
            }
        }
        return max + 1; // One higher than the current highest
    }

    /**
     * Shared logic to automatically find terminated jobs and report them exactly before the next
     * shell prompt prints out.
     */
    private static void reapBackgroundJobs() {
        if (activeJobs.isEmpty()) return;

        StringBuilder reapOutput = new StringBuilder();
        List<BackgroundJob> terminatedJobs = new ArrayList<>();
        int totalJobs = activeJobs.size();

        for (int i = 0; i < totalJobs; i++) {
            BackgroundJob job = activeJobs.get(i);

            if (!job.process.isAlive()) {
                String statusChar = " ";
                if (i == totalJobs - 1) {
                    statusChar = "+";
                } else if (i == totalJobs - 2) {
                    statusChar = "-";
                }

                // "Done" (4 chars) + 20 spaces = 24 padded characters total
                reapOutput
                        .append("[")
                        .append(job.jobId)
                        .append("]")
                        .append(statusChar)
                        .append("  Done                    ")
                        .append(job.rawCommand)
                        .append("\n");

                terminatedJobs.add(job);
            }
        }

        if (!terminatedJobs.isEmpty()) {
            activeJobs.removeAll(terminatedJobs);
            System.out.print(reapOutput.toString());
            System.out.flush();
        }
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        configureTerminal();
        Reader reader = new InputStreamReader(System.in);

        while (true) {
            // Automatic reaping validation rule right before rendering the shell prompt
            reapBackgroundJobs();

            System.out.print("$ ");
            System.out.flush();

            StringBuilder inputBuilder = new StringBuilder();
            boolean previousWasUnresolvedTab = false;

            while (true) {
                int code = reader.read();
                if (code == -1) System.exit(0);

                char ch = (char) code;
                if (ch == '\n' || ch == '\r') {
                    System.out.println();
                    break;
                }

                if (ch == '\t') {
                    String currentInput = inputBuilder.toString();

                    boolean singleQuoted = false;
                    boolean doubleQuoted = false;
                    int lastWordStart = 0;

                    for (int i = 0; i < currentInput.length(); i++) {
                        char c = currentInput.charAt(i);
                        if (c == '\'' && !doubleQuoted) {
                            singleQuoted = !singleQuoted;
                        } else if (c == '"' && !singleQuoted) {
                            doubleQuoted = !doubleQuoted;
                        } else if (Character.isWhitespace(c) && !singleQuoted && !doubleQuoted) {
                            lastWordStart = i + 1;
                        }
                    }

                    String rawLastWord = currentInput.substring(lastWordStart);
                    boolean isFirstArg = (lastWordStart == 0);

                    String activeCommand = null;
                    if (!isFirstArg) {
                        List<String> contextualTokens = lex(currentInput);
                        if (!contextualTokens.isEmpty()) {
                            activeCommand = contextualTokens.get(0);
                        }
                    }

                    String cleanedLastWord = rawLastWord;
                    if (cleanedLastWord.startsWith("'") || cleanedLastWord.startsWith("\"")) {
                        cleanedLastWord = cleanedLastWord.substring(1);
                    }
                    if (cleanedLastWord.endsWith("'") || cleanedLastWord.endsWith("\"")) {
                        cleanedLastWord =
                                cleanedLastWord.substring(0, cleanedLastWord.length() - 1);
                    }

                    List<String> candidates =
                            getCompletionCandidates(cleanedLastWord, isFirstArg, activeCommand);

                    if (candidates.isEmpty()) {
                        System.out.print("\u0007");
                        System.out.flush();
                        previousWasUnresolvedTab = false;
                        continue;
                    }

                    if (candidates.size() == 1) {
                        String match = candidates.get(0);
                        String suffix = match.substring(cleanedLastWord.length());

                        if (singleQuoted && !match.endsWith("/")) {
                            suffix += "' ";
                        } else if (doubleQuoted && !match.endsWith("/")) {
                            suffix += "\" ";
                        } else if (!singleQuoted && !doubleQuoted) {
                            if (match.contains(" ") && !match.endsWith("/")) {
                                String replacement = "'" + match + "' ";
                                suffix = replacement.substring(rawLastWord.length());
                            } else if (!match.endsWith("/")) {
                                suffix += " ";
                            }
                        }

                        inputBuilder.append(suffix);
                        System.out.print(suffix);
                        System.out.flush();
                        previousWasUnresolvedTab = false;
                        continue;
                    }

                    String sharedPrefix = computeCommonPrefix(candidates);
                    if (sharedPrefix.length() > cleanedLastWord.length()) {
                        String autocompletedPart = sharedPrefix.substring(cleanedLastWord.length());
                        inputBuilder.append(autocompletedPart);
                        System.out.print(autocompletedPart);
                        System.out.flush();
                        previousWasUnresolvedTab = false;
                    } else {
                        if (previousWasUnresolvedTab) {
                            System.out.println();
                            System.out.println(
                                    candidates.stream().collect(Collectors.joining("  ")) + "  ");
                            System.out.print("$ " + inputBuilder);
                            System.out.flush();
                            previousWasUnresolvedTab = false;
                        } else {
                            System.out.print("\u0007");
                            System.out.flush();
                            previousWasUnresolvedTab = true;
                        }
                    }
                    continue;
                }

                if (code == 127 || code == 8) {
                    if (inputBuilder.length() > 0) {
                        inputBuilder.deleteCharAt(inputBuilder.length() - 1);
                        System.out.print("\b \b");
                        System.out.flush();
                    }
                    previousWasUnresolvedTab = false;
                    continue;
                }

                inputBuilder.append(ch);
                System.out.print(ch);
                System.out.flush();
                previousWasUnresolvedTab = false;
            }

            String input = inputBuilder.toString().trim();
            if (input.isEmpty()) continue;

            ParsedCommand parsed = parseCommand(input);
            List<String> tokens = parsed.tokens;
            if (tokens.isEmpty()) continue;

            String stdoutFile = parsed.stdoutRedirect;
            String stderrFile = parsed.stderrRedirect;
            boolean stdoutAppend = parsed.stdoutAppend;
            boolean stderrAppend = parsed.stderrAppend;

            if (stdoutFile != null && !stdoutAppend)
                Files.writeString(resolveFile(stdoutFile).toPath(), "");
            if (stderrFile != null && !stderrAppend)
                Files.writeString(resolveFile(stderrFile).toPath(), "");

            String command = tokens.get(0);

            if (command.equals("exit")) {
                int exitCode = 0;
                if (tokens.size() > 1) {
                    try {
                        exitCode = Integer.parseInt(tokens.get(1));
                    } catch (NumberFormatException ignored) {
                    }
                }
                System.exit(exitCode);
            }

            if (command.equals("pwd")) {
                writeStdout(
                        currentDirectory.getAbsolutePath() + System.lineSeparator(),
                        stdoutFile,
                        stdoutAppend);
                continue;
            }

            if (command.equals("echo")) {
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i < tokens.size(); i++) {
                    if (i > 1) sb.append(" ");
                    sb.append(tokens.get(i));
                }
                sb.append(System.lineSeparator());
                writeStdout(sb.toString(), stdoutFile, stdoutAppend);
                continue;
            }

            if (command.equals("cd")) {
                if (tokens.size() < 2) continue;
                String path = tokens.get(1);
                File target = resolveCommandPath(path).getCanonicalFile();

                if (target.exists() && target.isDirectory()) {
                    currentDirectory = target;
                } else {
                    writeStderr(
                            "cd: " + path + ": No such file or directory\n",
                            stderrFile,
                            stderrAppend);
                }
                continue;
            }

            if (command.equals("jobs")) {
                StringBuilder jobsOutput = new StringBuilder();
                List<BackgroundJob> jobsToRemove = new ArrayList<>();
                int totalJobs = activeJobs.size();

                for (int i = 0; i < totalJobs; i++) {
                    BackgroundJob job = activeJobs.get(i);
                    boolean isAlive = job.process.isAlive();

                    String statusChar = " ";
                    if (i == totalJobs - 1) {
                        statusChar = "+";
                    } else if (i == totalJobs - 2) {
                        statusChar = "-";
                    }

                    if (isAlive) {
                        // "Running" (7 chars) + 17 spaces = 24 padded characters total
                        jobsOutput
                                .append("[")
                                .append(job.jobId)
                                .append("]")
                                .append(statusChar)
                                .append("  Running                 ")
                                .append(job.rawCommand)
                                .append(" &\n");
                    } else {
                        // "Done" (4 chars) + 20 spaces = 24 padded characters total
                        jobsOutput
                                .append("[")
                                .append(job.jobId)
                                .append("]")
                                .append(statusChar)
                                .append("  Done                    ")
                                .append(job.rawCommand)
                                .append("\n");

                        jobsToRemove.add(job);
                    }
                }

                activeJobs.removeAll(jobsToRemove);
                writeStdout(jobsOutput.toString(), stdoutFile, stdoutAppend);
                continue;
            }

            if (command.equals("complete")) {
                if (tokens.size() >= 3 && tokens.get(1).equals("-p")) {
                    String cmdTarget = tokens.get(2);
                    if (customCompletions.containsKey(cmdTarget)) {
                        String joinedWords = String.join(" ", customCompletions.get(cmdTarget));
                        String msg =
                                "complete -W \""
                                        + joinedWords
                                        + "\" "
                                        + cmdTarget
                                        + System.lineSeparator();
                        writeStdout(msg, stdoutFile, stdoutAppend);
                    } else {
                        String msg =
                                "complete: "
                                        + cmdTarget
                                        + ": no completion specification"
                                        + System.lineSeparator();
                        writeStdout(msg, stdoutFile, stdoutAppend);
                    }
                } else if (tokens.size() >= 4 && tokens.get(1).equals("-W")) {
                    String rawWords = tokens.get(2);
                    String cmdTarget = tokens.get(3);
                    List<String> wordsList = Arrays.asList(rawWords.split("\\s+"));
                    customCompletions.put(cmdTarget, wordsList);
                }
                continue;
            }

            if (command.equals("type")) {
                if (tokens.size() < 2) continue;
                String cmd = tokens.get(1);
                String output;

                if (BUILTINS.contains(cmd)) {
                    output = cmd + " is a shell builtin" + System.lineSeparator();
                } else {
                    String executable = findExecutable(cmd);
                    if (executable != null) {
                        output = cmd + " is " + executable + System.lineSeparator();
                    } else {
                        output = cmd + ": not found" + System.lineSeparator();
                    }
                }
                writeStdout(output, stdoutFile, stdoutAppend);
                continue;
            }

            String executable = findExecutable(command);
            if (executable != null) {
                List<String> commandLine = new ArrayList<>(tokens);
                if (command.contains(File.separator)) {
                    commandLine.set(0, executable);
                }

                ProcessBuilder pb = new ProcessBuilder(commandLine);
                pb.directory(currentDirectory);
                pb.redirectInput(ProcessBuilder.Redirect.INHERIT);

                if (stdoutFile != null) {
                    pb.redirectOutput(
                            stdoutAppend
                                    ? ProcessBuilder.Redirect.appendTo(resolveFile(stdoutFile))
                                    : ProcessBuilder.Redirect.to(resolveFile(stdoutFile)));
                } else {
                    pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                }

                if (stderrFile != null) {
                    pb.redirectError(
                            stderrAppend
                                    ? ProcessBuilder.Redirect.appendTo(resolveFile(stderrFile))
                                    : ProcessBuilder.Redirect.to(resolveFile(stderrFile)));
                } else {
                    pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                }

                Process process = pb.start();

                if (parsed.isBackground) {
                    long pid = process.pid();
                    int assignedId =
                            getNextJobId(); // Dynamic ID lookup according to recycling metrics
                    System.out.print("[" + assignedId + "] " + pid + "\n");
                    System.out.flush();

                    String rawJobCommand = commandLine.stream().collect(Collectors.joining(" "));
                    activeJobs.add(new BackgroundJob(assignedId, process, rawJobCommand));
                } else {
                    process.waitFor();
                }
            } else {
                writeStderr(command + ": command not found\n", stderrFile, stderrAppend);
            }
        }
    }
}
