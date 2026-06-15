static String resolve(String path) {
    Deque<String> stack = new ArrayDeque<>();

    for (String part : path.split("/")) {
        if (part.equals("") || part.equals(".")) continue;

        if (part.equals("..")) {
            if (!stack.isEmpty()) stack.pollLast();
        } else {
            stack.addLast(part);
        }
    }

    StringBuilder sb = new StringBuilder();
    if (stack.isEmpty()) return "/";

    for (String dir : stack) {
        sb.append("/").append(dir);
    }

    return sb.toString();
}