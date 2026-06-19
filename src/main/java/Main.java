import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.File;

public class Main {

    private static File currentDirectory =
            new File(System.getProperty("user.dir"));

    public static void main(String[] args) throws Exception {
        BufferedReader reader =
                new BufferedReader(new InputStreamReader(System.in));

        while (true) {
            System.out.print("$ ");
            System.out.flush();

            String input = reader.readLine();
            if (input == null) {
                break;
            }

            input = input.trim();
            if (input.isEmpty()) {
                continue;
            }

            String[] parts = input.split("\\s+");
            String command = parts[0];

            // exit 0
            if (command.equals("exit")
                    && parts.length > 1
                    && parts[1].equals("0")) {
                break;
            }

            // echo
            else if (command.equals("echo")) {
                if (parts.length > 1) {
                    System.out.println(input.substring(5));
                } else {
                    System.out.println();
                }
            }

            // pwd
            else if (command.equals("pwd")) {
                System.out.println(
                        currentDirectory.getCanonicalPath());
            }

            // cd
            else if (command.equals("cd")) {
                String path =
                        (parts.length > 1) ? parts[1] : "~";

                File newDir;

                if (path.equals("~")) {
                    newDir =
                            new File(System.getenv("HOME"));
                } else {
                    File file = new File(path);

                    if (file.isAbsolute()) {
                        newDir = file;
                    } else {
                        newDir =
                                new File(currentDirectory,
                                         path);
                    }
                }

                newDir = newDir.getCanonicalFile();

                if (newDir.exists()
                        && newDir.isDirectory()) {
                    currentDirectory = newDir;
                } else {
                    System.out.println(
                            "cd: " + path
                                    + ": No such file or directory");
                }
            }

            // type
            else if (command.equals("type")) {
                if (parts.length < 2) {
                    continue;
                }

                String cmd = parts[1];

                if (cmd.equals("echo")
                        || cmd.equals("exit")
                        || cmd.equals("type")
                        || cmd.equals("pwd")
                        || cmd.equals("cd")) {

                    System.out.println(
                            cmd + " is a shell builtin");
                } else {
                    File executable =
                            findExecutable(cmd);

                    if (executable != null) {
                        System.out.println(
                                cmd + " is "
                                        + executable
                                        .getAbsolutePath());
                    } else {
                        System.out.println(
                                cmd + ": not found");
                    }
                }
            }

            // external commands
            else {
                File executable =
                        findExecutable(command);

                if (executable == null) {
                    System.out.println(
                            command
                                    + ": command not found");
                } else {
                    ProcessBuilder pb =
                            new ProcessBuilder(parts);

                    pb.directory(currentDirectory);
                    pb.inheritIO();

                    Process process = pb.start();
                    process.waitFor();
                }
            }
        }
    }

    private static File findExecutable(
            String command) {

        String pathEnv = System.getenv("PATH");

        if (pathEnv == null
                || pathEnv.isEmpty()) {
            return null;
        }

        String[] dirs =
                pathEnv.split(File.pathSeparator);

        for (String dir : dirs) {
            File file =
                    new File(dir, command);

            if (file.exists()
                    && file.isFile()) {
                return file; // FIRST match wins
            }
        }

        return null;
    }
}