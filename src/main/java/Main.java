import java.util.Scanner;
import java.util.Set;

public class Main {
    public static void main(String[] args) {
        Scanner scanner = new Scanner(System.in);

        Set<String> builtins = Set.of("echo", "exit", "type");

        while (true) {
            System.out.print("$ ");
            String input = scanner.nextLine();

            if (input.equals("exit 0")) {
                break;
            }

            String[] parts = input.split(" ", 2);
            String command = parts[0];

            if (command.equals("echo")) {
                if (parts.length > 1) {
                    System.out.println(parts[1]);
                } else {
                    System.out.println();
                }
            } 
            else if (command.equals("type")) {
                if (parts.length > 1) {
                    String arg = parts[1];

                    if (builtins.contains(arg)) {
                        System.out.println(arg + " is a shell builtin");
                    } else {
                        System.out.println(arg + ": not found");
                    }
                }
            }
            else {
                System.out.println(command + ": not found");
            }
        }
    }
}