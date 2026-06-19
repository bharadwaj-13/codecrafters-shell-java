import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A small Unix-like shell.
 *
 * <p>Implements: REPL loop, builtins (exit/echo/type/pwd/cd/jobs), PATH lookup, external command
 * execution, quoting/parsing, stdout/stderr redirection, background jobs with reaping, and
 * pipelines.
 */
public class Main {

    /** Current working directory (we track it ourselves; the JVM cwd never changes). */
    static Path currentDir;

    /** Active background jobs. */
    static final List<Job> jobs = new ArrayList<>();

    static final Set<String> BUILTINS =
            new HashSet<>(Arrays.asList("exit", "echo", "type", "pwd", "cd", "jobs"));

    public static void main(String[] args) {
        currentDir = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));

        while (true) {
            reapJobs(); // report finished background jobs before the prompt
            System.out.print("$ ");
            System.out.flush();

            String line;
            try {
                line = reader.readLine();
            } catch (IOException e) {
                break;
            }
            if (line == null) {
                break; // EOF (Ctrl-D)
            }

            List<Token> tokens = tokenize(line);
            if (tokens.isEmpty()) {
                continue;
            }

            Pipeline pipeline = parse(tokens);
            if (pipeline.commands.isEmpty()) {
                continue;
            }

            try {
                execute(pipeline);
            } catch (Exception e) {
                System.err.println(e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------
    // Tokenizer  (handles quoting and operators)
    // ------------------------------------------------------------------

    enum TType {
        WORD,
        PIPE,
        REDIR,
        AMP
    }

    static final class Token {
        TType type;
        String text; // WORD
        int fd; // REDIR
        boolean append; // REDIR

        static Token word(String s) {
            Token t = new Token();
            t.type = TType.WORD;
            t.text = s;
            return t;
        }

        static Token pipe() {
            Token t = new Token();
            t.type = TType.PIPE;
            return t;
        }

        static Token amp() {
            Token t = new Token();
            t.type = TType.AMP;
            return t;
        }

        static Token redir(int fd, boolean append) {
            Token t = new Token();
            t.type = TType.REDIR;
            t.fd = fd;
            t.append = append;
            return t;
        }
    }

    static List<Token> tokenize(String line) {
        List<Token> tokens = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean hasWord = false; // a word has started (even if empty, e.g. "")
        boolean quoted = false; // current word was built using quotes/escapes
        int n = line.length();
        int i = 0;

        while (i < n) {
            char c = line.charAt(i);

            if (c == '\'') { // single quotes: everything literal
                hasWord = true;
                quoted = true;
                i++;
                while (i < n && line.charAt(i) != '\'') {
                    cur.append(line.charAt(i));
                    i++;
                }
                if (i < n) i++; // skip closing quote
            } else if (c == '"') { // double quotes
                hasWord = true;
                quoted = true;
                i++;
                while (i < n && line.charAt(i) != '"') {
                    char d = line.charAt(i);
                    if (d == '\\' && i + 1 < n) {
                        char e = line.charAt(i + 1);
                        if (e == '\\' || e == '$' || e == '"' || e == '`' || e == '\n') {
                            cur.append(e);
                            i += 2; // backslash escapes only these
                        } else {
                            cur.append(d);
                            i++; // otherwise backslash is literal
                        }
                    } else {
                        cur.append(d);
                        i++;
                    }
                }
                if (i < n) i++; // skip closing quote
            } else if (c == '\\') { // backslash outside quotes
                if (i + 1 < n) {
                    cur.append(line.charAt(i + 1));
                    hasWord = true;
                    quoted = true;
                    i += 2;
                } else {
                    i++;
                }
            } else if (c == ' ' || c == '\t') {
                flushWord(tokens, cur, hasWord);
                hasWord = false;
                quoted = false;
                i++;
            } else if (c == '|') {
                flushWord(tokens, cur, hasWord);
                hasWord = false;
                quoted = false;
                tokens.add(Token.pipe());
                i++;
            } else if (c == '&') {
                flushWord(tokens, cur, hasWord);
                hasWord = false;
                quoted = false;
                tokens.add(Token.amp());
                i++;
            } else if (c == '>') {
                int fd = 1;
                String w = cur.toString();
                if (hasWord && !quoted && (w.equals("1") || w.equals("2"))) {
                    fd = Integer.parseInt(w); // fd specifier glued to '>'
                    cur.setLength(0);
                } else {
                    flushWord(tokens, cur, hasWord);
                }
                hasWord = false;
                quoted = false;
                boolean append = false;
                if (i + 1 < n && line.charAt(i + 1) == '>') {
                    append = true;
                    i += 2;
                } else {
                    i++;
                }
                tokens.add(Token.redir(fd, append));
            } else {
                cur.append(c);
                hasWord = true;
                i++;
            }
        }
        flushWord(tokens, cur, hasWord);
        return tokens;
    }

    private static void flushWord(List<Token> tokens, StringBuilder cur, boolean hasWord) {
        if (hasWord) {
            tokens.add(Token.word(cur.toString()));
        }
        cur.setLength(0);
    }

    // ------------------------------------------------------------------
    // Parser
    // ------------------------------------------------------------------

    static final class Redir {
        int fd;
        boolean append;
        String target;
    }

    static final class SimpleCommand {
        final List<String> argv = new ArrayList<>();
        final List<Redir> redirs = new ArrayList<>();
    }

    static final class Pipeline {
        final List<SimpleCommand> commands = new ArrayList<>();
        boolean background = false;
    }

    static Pipeline parse(List<Token> tokens) {
        Pipeline pl = new Pipeline();

        if (!tokens.isEmpty() && tokens.get(tokens.size() - 1).type == TType.AMP) {
            pl.background = true;
            tokens = tokens.subList(0, tokens.size() - 1);
        }

        SimpleCommand cur = new SimpleCommand();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            switch (t.type) {
                case WORD:
                    cur.argv.add(t.text);
                    break;
                case PIPE:
                    pl.commands.add(cur);
                    cur = new SimpleCommand();
                    break;
                case REDIR:
                    if (i + 1 < tokens.size() && tokens.get(i + 1).type == TType.WORD) {
                        Redir r = new Redir();
                        r.fd = t.fd;
                        r.append = t.append;
                        r.target = tokens.get(i + 1).text;
                        cur.redirs.add(r);
                        i++;
                    }
                    break;
                default:
                    break;
            }
        }
        pl.commands.add(cur);
        pl.commands.removeIf(sc -> sc.argv.isEmpty() && sc.redirs.isEmpty());
        return pl;
    }

    // ------------------------------------------------------------------
    // Execution
    // ------------------------------------------------------------------

    static void execute(Pipeline pl) throws Exception {
        if (pl.commands.size() == 1) {
            SimpleCommand cmd = pl.commands.get(0);
            if (pl.background) {
                runBackground(cmd);
            } else {
                runForeground(cmd);
            }
        } else {
            runPipeline(pl.commands);
        }
    }

    static void runForeground(SimpleCommand cmd) throws Exception {
        if (cmd.argv.isEmpty()) {
            applyEmptyRedirs(cmd);
            return;
        }
        String name = cmd.argv.get(0);

        if (BUILTINS.contains(name)) {
            PrintStream out = System.out;
            PrintStream err = System.err;
            List<Closeable> toClose = new ArrayList<>();
            try {
                for (Redir r : cmd.redirs) {
                    PrintStream ps =
                            new PrintStream(
                                    new FileOutputStream(resolveFile(r.target), r.append), true);
                    toClose.add(ps);
                    if (r.fd == 2) err = ps;
                    else out = ps;
                }
                runBuiltin(cmd.argv, out, err);
            } finally {
                for (Closeable c : toClose) closeQuietly(c);
            }
            return;
        }

        String exe = findExecutable(name);
        if (exe == null) {
            applyEmptyRedirs(cmd); // redirections are created even when command is missing
            System.out.println(name + ": command not found");
            return;
        }

        System.out.flush();
        System.err.flush();
        ProcessBuilder pb = new ProcessBuilder();
        List<String> argv = new ArrayList<>(cmd.argv);
        argv.set(0, exe);
        pb.command(argv);
        pb.directory(currentDir.toFile());
        pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
        pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
        applyExternalRedirs(pb, cmd);
        Process p = pb.start();
        p.waitFor();
    }

    static void runBuiltin(List<String> argv, PrintStream out, PrintStream err) {
        String name = argv.get(0);
        switch (name) {
            case "exit":
                {
                    int code = 0;
                    if (argv.size() > 1) {
                        try {
                            code = Integer.parseInt(argv.get(1));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    System.out.flush();
                    System.exit(code);
                    break;
                }
            case "echo":
                {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 1; i < argv.size(); i++) {
                        if (i > 1) sb.append(' ');
                        sb.append(argv.get(i));
                    }
                    out.println(sb.toString());
                    break;
                }
            case "pwd":
                out.println(currentDir.toString());
                break;
            case "cd":
                doCd(argv, err);
                break;
            case "type":
                doType(argv, out);
                break;
            case "jobs":
                doJobs(out);
                break;
            default:
                break;
        }
    }

    static void doCd(List<String> argv, PrintStream err) {
        String orig = argv.size() > 1 ? argv.get(1) : "~";
        String target = orig;
        String home = System.getenv("HOME");
        if (target.equals("~")) {
            target = home;
        } else if (target.startsWith("~/")) {
            target = home + target.substring(1);
        }
        if (target == null || target.isEmpty()) {
            return;
        }
        Path p = target.startsWith("/") ? Paths.get(target) : currentDir.resolve(target);
        p = p.normalize();
        if (p.toFile().isDirectory()) {
            currentDir = p.toAbsolutePath().normalize();
        } else {
            err.println("cd: " + orig + ": No such file or directory");
        }
    }

    static void doType(List<String> argv, PrintStream out) {
        for (int i = 1; i < argv.size(); i++) {
            String name = argv.get(i);
            if (BUILTINS.contains(name)) {
                out.println(name + " is a shell builtin");
            } else {
                String full = findExecutablePath(name);
                if (full != null) {
                    out.println(name + " is " + full);
                } else {
                    out.println(name + ": not found");
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Background jobs
    // ------------------------------------------------------------------

    static final class Job {
        int id;
        long pid;
        Process process;
        String command; // command line for display (without trailing &)
    }

    /** Format one job line, e.g. "[1]+ Running sleep 10 &". */
    static String formatJob(Job j, char marker, boolean running) {
        String status = running ? "Running" : "Done";
        String cmd = running ? (j.command + " &") : j.command;
        return String.format("[%d]%c  %-24s%s", j.id, marker, status, cmd);
    }

    /** '+' for the highest job number, '-' for the second-highest, ' ' otherwise. */
    static char markerFor(Job j, List<Job> sortedById) {
        int n = sortedById.size();
        if (n >= 1 && sortedById.get(n - 1) == j) return '+';
        if (n >= 2 && sortedById.get(n - 2) == j) return '-';
        return ' ';
    }

    static void runBackground(SimpleCommand cmd) throws Exception {
        if (cmd.argv.isEmpty()) {
            return;
        }
        String name = cmd.argv.get(0);
        if (BUILTINS.contains(name)) {
            runForeground(cmd); // builtins backgrounded: just run them
            return;
        }
        String exe = findExecutable(name);
        if (exe == null) {
            System.out.println(name + ": command not found");
            return;
        }

        System.out.flush();
        System.err.flush();
        ProcessBuilder pb = new ProcessBuilder();
        List<String> argv = new ArrayList<>(cmd.argv);
        argv.set(0, exe);
        pb.command(argv);
        pb.directory(currentDir.toFile());
        pb.redirectInput(new File("/dev/null"));
        pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
        applyExternalRedirs(pb, cmd);
        Process p = pb.start();

        Job j = new Job();
        j.id = nextJobId();
        j.pid = p.pid();
        j.process = p;
        j.command = String.join(" ", cmd.argv);
        jobs.add(j);

        System.out.println("[" + j.id + "] " + j.pid);
        System.out.flush();
    }

    /**
     * Report finished background jobs (Done lines) and remove them. Used before every prompt.
     * Markers are computed over the full current job list.
     */
    static void reapJobs() {
        if (jobs.isEmpty()) {
            return;
        }
        jobs.sort((a, b) -> Integer.compare(a.id, b.id));
        boolean any = false;
        for (Job j : jobs) {
            if (!j.process.isAlive()) {
                System.out.println(formatJob(j, markerFor(j, jobs), false));
                any = true;
            }
        }
        if (any) {
            jobs.removeIf(j -> !j.process.isAlive());
            System.out.flush();
        }
    }

    /** The `jobs` builtin: list all jobs, then reap finished ones. */
    static void doJobs(PrintStream out) {
        jobs.sort((a, b) -> Integer.compare(a.id, b.id));
        for (Job j : jobs) {
            boolean running = j.process.isAlive();
            out.println(formatJob(j, markerFor(j, jobs), running));
        }
        jobs.removeIf(j -> !j.process.isAlive());
    }

    static int nextJobId() {
        Set<Integer> used = new HashSet<>();
        for (Job j : jobs) used.add(j.id);
        int id = 1;
        while (used.contains(id)) id++;
        return id;
    }

    // ------------------------------------------------------------------
    // Pipelines
    // ------------------------------------------------------------------

    static void runPipeline(List<SimpleCommand> stages) throws Exception {
        // If every stage is an existing external command, connect them with real
        // OS pipes via startPipeline so that SIGPIPE propagates (needed for e.g.
        // `tail -f | head`). If a builtin is involved, fall back to the threaded path.
        boolean allExternal = true;
        for (SimpleCommand s : stages) {
            String name = s.argv.isEmpty() ? "" : s.argv.get(0);
            if (BUILTINS.contains(name) || findExecutable(name) == null) {
                allExternal = false;
                break;
            }
        }
        if (allExternal) {
            runExternalPipeline(stages);
        } else {
            runMixedPipeline(stages);
        }
    }

    /** Pipeline of only external commands: real OS pipes via ProcessBuilder.startPipeline. */
    static void runExternalPipeline(List<SimpleCommand> stages) throws Exception {
        int n = stages.size();
        System.out.flush();
        System.err.flush();
        List<ProcessBuilder> pbs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            SimpleCommand cmd = stages.get(i);
            ProcessBuilder pb = new ProcessBuilder();
            List<String> argv = new ArrayList<>(cmd.argv);
            argv.set(0, findExecutable(cmd.argv.get(0)));
            pb.command(argv);
            pb.directory(currentDir.toFile());
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
            if (i == 0) pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
            if (i == n - 1) pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
            // file redirections only make sense at the ends; apply what we can
            for (Redir r : cmd.redirs) {
                File f = resolveFile(r.target);
                ProcessBuilder.Redirect rd =
                        r.append
                                ? ProcessBuilder.Redirect.appendTo(f)
                                : ProcessBuilder.Redirect.to(f);
                if (r.fd == 2) pb.redirectError(rd);
                else if (i == n - 1) pb.redirectOutput(rd);
            }
            pbs.add(pb);
        }
        List<Process> ps = ProcessBuilder.startPipeline(pbs);
        for (Process p : ps) p.waitFor();
        System.out.flush();
    }

    /** Pipeline containing at least one builtin: bridge stages with threads. */
    static void runMixedPipeline(List<SimpleCommand> stages) throws Exception {
        int n = stages.size();
        PipedInputStream[] pin = new PipedInputStream[n];
        PipedOutputStream[] pout = new PipedOutputStream[n];
        for (int k = 0; k < n - 1; k++) {
            pout[k] = new PipedOutputStream();
            pin[k + 1] = new PipedInputStream(pout[k], 1 << 16);
        }

        List<Process> procs = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();
        System.out.flush();
        System.err.flush();

        for (int i = 0; i < n; i++) {
            final SimpleCommand cmd = stages.get(i);
            final boolean first = (i == 0);
            final boolean last = (i == n - 1);
            final InputStream in = first ? null : pin[i];
            final OutputStream out = last ? null : pout[i];
            String name = cmd.argv.isEmpty() ? "" : cmd.argv.get(0);

            if (BUILTINS.contains(name)) {
                Thread t = new Thread(() -> runBuiltinStage(cmd, in, out, last));
                t.start();
                threads.add(t);
                continue;
            }

            String exe = findExecutable(name);
            if (exe == null) {
                System.out.println(name + ": command not found");
                if (!last && out != null) closeQuietly(out);
                if (in != null) threads.add(drain(in));
                continue;
            }

            ProcessBuilder pb = new ProcessBuilder();
            List<String> argv = new ArrayList<>(cmd.argv);
            argv.set(0, exe);
            pb.command(argv);
            pb.directory(currentDir.toFile());
            pb.redirectInput(
                    first ? ProcessBuilder.Redirect.INHERIT : ProcessBuilder.Redirect.PIPE);
            pb.redirectOutput(
                    last ? ProcessBuilder.Redirect.INHERIT : ProcessBuilder.Redirect.PIPE);
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
            boolean outRedirected = false;
            for (Redir r : cmd.redirs) {
                File f = resolveFile(r.target);
                if (r.fd == 2) {
                    pb.redirectError(
                            r.append
                                    ? ProcessBuilder.Redirect.appendTo(f)
                                    : ProcessBuilder.Redirect.to(f));
                } else {
                    pb.redirectOutput(
                            r.append
                                    ? ProcessBuilder.Redirect.appendTo(f)
                                    : ProcessBuilder.Redirect.to(f));
                    outRedirected = true;
                }
            }
            Process p = pb.start();
            procs.add(p);

            if (!first) {
                threads.add(pump(in, p.getOutputStream(), true));
            }
            if (!last) {
                if (outRedirected) {
                    closeQuietly(out); // output went to a file; downstream gets EOF
                } else {
                    threads.add(pump(p.getInputStream(), out, true));
                }
            }
        }

        for (Process p : procs) p.waitFor();
        for (Thread t : threads) t.join();
        System.out.flush();
    }

    /** Run a builtin as one stage of a pipeline. */
    static void runBuiltinStage(SimpleCommand cmd, InputStream in, OutputStream out, boolean last) {
        PrintStream stageOut = last ? System.out : new PrintStream(out, true);
        PrintStream stageErr = System.err;
        List<Closeable> toClose = new ArrayList<>();
        try {
            for (Redir r : cmd.redirs) {
                PrintStream ps =
                        new PrintStream(
                                new FileOutputStream(resolveFile(r.target), r.append), true);
                toClose.add(ps);
                if (r.fd == 2) stageErr = ps;
                else stageOut = ps;
            }
            if (in != null) { // builtins ignore stdin; drain to avoid deadlock
                byte[] buf = new byte[4096];
                while (in.read(buf) != -1) {}
            }
            runBuiltin(cmd.argv, stageOut, stageErr);
        } catch (IOException ignored) {
        } finally {
            for (Closeable c : toClose) closeQuietly(c);
            if (!last && out != null) {
                closeQuietly(out);
            } else {
                stageOut.flush();
            }
        }
    }

    static Thread pump(InputStream src, OutputStream dst, boolean closeDst) {
        Thread t =
                new Thread(
                        () -> {
                            try {
                                byte[] buf = new byte[8192];
                                int r;
                                while ((r = src.read(buf)) != -1) {
                                    dst.write(buf, 0, r);
                                    dst.flush();
                                }
                            } catch (IOException ignored) {
                            } finally {
                                if (closeDst) closeQuietly(dst);
                            }
                        });
        t.start();
        return t;
    }

    static Thread drain(InputStream src) {
        Thread t =
                new Thread(
                        () -> {
                            try {
                                byte[] buf = new byte[4096];
                                while (src.read(buf) != -1) {}
                            } catch (IOException ignored) {
                            }
                        });
        t.start();
        return t;
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    static void applyExternalRedirs(ProcessBuilder pb, SimpleCommand cmd) {
        for (Redir r : cmd.redirs) {
            File f = resolveFile(r.target);
            if (r.fd == 2) {
                pb.redirectError(
                        r.append
                                ? ProcessBuilder.Redirect.appendTo(f)
                                : ProcessBuilder.Redirect.to(f));
            } else {
                pb.redirectOutput(
                        r.append
                                ? ProcessBuilder.Redirect.appendTo(f)
                                : ProcessBuilder.Redirect.to(f));
            }
        }
    }

    static void applyEmptyRedirs(SimpleCommand cmd) {
        for (Redir r : cmd.redirs) {
            try {
                new FileOutputStream(resolveFile(r.target), r.append).close();
            } catch (IOException ignored) {
            }
        }
    }

    static File resolveFile(String target) {
        File f = new File(target);
        if (!f.isAbsolute()) {
            f = currentDir.resolve(target).toFile();
        }
        return f;
    }

    /** Returns the string to hand to ProcessBuilder (bare name for PATH hits), or null. */
    static String findExecutable(String name) {
        if (name.contains("/")) {
            File f = resolveFile(name);
            return (f.isFile() && f.canExecute()) ? f.getAbsolutePath() : null;
        }
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(File.pathSeparator)) {
            if (dir.isEmpty()) continue;
            File f = new File(dir, name);
            if (f.isFile() && f.canExecute()) return name;
        }
        return null;
    }

    /** Returns the full path of an executable (for `type`), or null. */
    static String findExecutablePath(String name) {
        if (name.contains("/")) {
            File f = resolveFile(name);
            return (f.isFile() && f.canExecute()) ? f.getAbsolutePath() : null;
        }
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(File.pathSeparator)) {
            if (dir.isEmpty()) continue;
            File f = new File(dir, name);
            if (f.isFile() && f.canExecute()) return f.getAbsolutePath();
        }
        return null;
    }

    static void closeQuietly(Closeable c) {
        try {
            c.close();
        } catch (IOException ignored) {
        }
    }
}
