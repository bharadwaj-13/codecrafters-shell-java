import java.io.File;
import java.util.*;

public class Solution {

    public static void cd(String path) {
        try {
            String current = System.getProperty("user.dir");

            // If absolute path, just delegate
            if (path.startsWith("/")) {
                changeDir(path);
                return;
            }

            // Build stack from current directory
            Deque<String> stack = new ArrayDeque<>();
            for (String part : current.split("/")) {
                if (!part.isEmpty()) stack.addLast(part);
            }

            // Process relative path
            String[] parts = path.split("/");
            for (String part : parts) {
                if (part.equals("") || part.equals(".")) {
                    continue;
                } else if (part.equals("..")) {
                    if (!stack.isEmpty()) stack.pollLast();
                } else {
                    stack.addLast(part);
                }
            }

            // Build final path
            StringBuilder newPath = new StringBuilder();
            if (stack.isEmpty()) {
                newPath.append("/");
            } else {
                for (String dir : stack) {
                    newPath.append("/").append(dir);
                }
            }

            changeDir(newPath.toString());

        } catch (Exception e) {
            // fallback error
            System.out.println("cd: " + path + ": No such file or directory");
        }
    }

    private static void changeDir(String path) {
        File dir = new File(path);

        if (dir.exists() && dir.isDirectory()) {
            System.setProperty("user.dir", dir.getAbsolutePath());
        } else {
            System.out.println("cd: " + path + ": No such file or directory");
        }
    }
}