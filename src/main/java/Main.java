import java.io.BufferedReader;
import java.io.InputStreamReader;

public class Main {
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

            // pwd
            else if (command.equals("pwd")) {
                System.out.println(
                        System.getProperty("user.dir"));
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
                        || cmd.equals("pwd")) {
                    System.out.println(
                            cmd + " is a shell builtin");
                } else {
                    System.out.println(
                            cmd + ": not found");
                }
            }

            // unknown command
            else {
                System.out.println(
                        command + ": command not found");
            }
        }
    }
}