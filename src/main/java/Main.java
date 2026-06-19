import java.io.*;
import java.util.*;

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
                if (input.length() > 5) {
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
                    File f = new File(path);

                    if (f.isAbsolute()) {
                        newDir = f;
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
                                        + executable.getAbsolutePath());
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
                    List<String> cmd =
                            new ArrayList<>();
                    cmd.add(
                            executable.getAbsolutePath());

                    for (int i = 1;
                         i < parts.length;
                         i++) {
                        cmd.add(parts[i]);
                    }

                    ProcessBuilder pb =
                            new ProcessBuilder(cmd);

                    pb.directory(currentDirectory);
                    pb.inheritIO();

                    Process p = pb.start();
                    p.waitFor();
                }
            }
        }
    }

    private static File findExecutable(
            String command) {

        String path = System.getenv("PATH");

        if (path == null
                || path.isEmpty()) {
            return null;
        }

        String[] dirs =
                path.split(File.pathSeparator);

        // DO NOT SORT OR REVERSE.
        // First match in PATH wins.
        for (String dir : dirs) {
            File file =
                    new File(dir, command);

            if (file.exists()
                    && file.isFile()
                    && file.canExecute()) {
                return file;
            }
        }

        return null;
    }
}