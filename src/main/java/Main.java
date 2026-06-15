import java.util.*;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner sc = new Scanner(System.in);

        while (true) {
            System.out.print("$ ");
            if (!sc.hasNextLine()) break;

            String input = sc.nextLine();

            if (input.equals("exit")) break;

            if (input.startsWith("cd ")) {
                String path = input.substring(3).trim();
                // call your cd logic here
            } else if (input.equals("pwd")) {
                System.out.println(System.getProperty("user.dir"));
            }
        }
    }
}