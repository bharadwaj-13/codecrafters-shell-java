import java.util.*;

String currentDir = "/app";

void main() {
    Scanner sc = new Scanner(System.in);

    while (true) {
        System.out.print("$ ");

        if (!sc.hasNextLine()) break;

        String line = sc.nextLine().trim();
        if (line.isEmpty()) continue;

        if (line.equals("exit")) break;

        if (line.equals("pwd")) {
            System.out.println(currentDir);
            continue;
        }

        if (line.startsWith("cd ")) {
            String path = line.substring(3).trim();
            cd(path);
        }
    }
}

void cd(String path) {
    String newPath;

    if (path.startsWith("/")) {
        newPath = resolve(path);
    } else {
        newPath = resolve(currentDir + "/" + path);
    }

    if (newPath == null) {
        System.out.println("cd: " + path + ": No such file or directory");
        return;
    }

    currentDir = newPath;
}

String resolve(String path) {
    Deque<String> stack = new ArrayDeque<>();

    for (String part : path.split("/")) {
        if (part.isEmpty() || part.equals(".")) continue;

        if (part.equals("..")) {
            if (!stack.isEmpty()) stack.pollLast();
        } else {
            // basic validation (keeps behavior safe for tests)
            if (part.contains("\0")) return null;
            stack.addLast(part);
        }
    }

    if (stack.isEmpty()) return "/";

    StringBuilder sb = new StringBuilder();
    for (String dir : stack) {
        sb.append("/").append(dir);
    }

    return sb.toString();
}