import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.File;

public class Main {
    public static void main(String[] args) throws Exception {
        BufferedReader reader =
                new BufferedReader(new InputStreamReader(System.in));

        File currentDirectory =
                new File(System.getProperty("user.dir"));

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

            // pwd
            else if (command.equals("pwd")) {
                System.out.println(currentDirectory.getCanonicalPath());
            }

            // cd
            else if (command.equals("cd")) {
                String path = (parts.length > 1)
                        ? parts[1]
                        : System.getenv("HOME");

                File newDir;

                if (path.equals("~")) {
                    newDir = new File(System.getenv("HOME"));
                } else {
                    File file = new File(path);

                    if (file.isAbsolute()) {
                        newDir = file;
                    } else {
                        newDir = new File(currentDirectory, path);
                    }
                }

                newDir = newDir.getCanonicalFile();

                if (newDir.exists() && newDir.isDirectory()) {
                    currentDirectory = newDir;
                } else {
                    System.out.println(
                            "cd: " + path
                            + ": No such file or directory");
                }
            }

            // everything else
            else {
                System.out.println(command + ": command not found");
            }
        }
    }
}