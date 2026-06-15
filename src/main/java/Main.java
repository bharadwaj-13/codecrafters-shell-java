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
    try {
        String newPath;

        if (path.startsWith("/")) {
            newPath = resolve(path);
        } else {
            newPath = resolve(currentDir + "/" + path);
        }

        currentDir = newPath;

    } catch (Exception e) {
        System.out.println("cd: " + path + ": No such file or directory");
    }
}

String resolve(String path) {
    Deque<String> stack = new ArrayDeque<>();

    for (String part : path.split("/")) {
        if (part.isEmpty() || part.equals(".")) continue;

        if (part.equals("..")) {
            if (!stack.isEmpty()) stack.pollLast();
        } else {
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