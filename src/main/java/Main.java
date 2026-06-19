private static void executePipeline(String input) throws Exception {
    String[] parts = input.split("\\s*\\|\\s*");
    List<Process> processes = new ArrayList<>();

    for (int i = 0; i < parts.length; i++) {
        List<String> tokens = tokenize(parts[i].trim());
        if (tokens.isEmpty()) continue;

        String cmdName = tokens.get(0);
        List<String> cmdArgs = tokens.subList(1, tokens.size());

        if (Set.of("echo", "type", "pwd").contains(cmdName)) {
            String output = executeBuiltinInPipe(cmdName, cmdArgs);
            if (i == parts.length - 1) {
                System.out.print(output);
            } else {
                ProcessBuilder pb = new ProcessBuilder("cat");
                Process cat = pb.start();
                try (PrintWriter pw = new PrintWriter(cat.getOutputStream(), true)) {
                    pw.print(output);
                }
                processes.add(cat);
            }
            continue;
        }

        String execPath = findInPath(cmdName);
        if (execPath == null) {
            System.out.println(cmdName + ": command not found");
            return;
        }

        ProcessBuilder pb = new ProcessBuilder();
        List<String> full = new ArrayList<>();
        full.add(execPath);
        full.addAll(cmdArgs);
        pb.command(full);
        pb.directory(cwd.toFile());
        pb.redirectError(ProcessBuilder.Redirect.INHERIT);

        if (i < parts.length - 1) {
            pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
        } else {
            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        }

        Process proc = pb.start();
        processes.add(proc);
    }

    // Improved pipe transfer with flushing
    for (int i = 0; i < processes.size() - 1; i++) {
        Process from = processes.get(i);
        Process to = processes.get(i + 1);
        new Thread(() -> {
            try {
                byte[] buffer = new byte[8192];
                int len;
                InputStream is = from.getInputStream();
                OutputStream os = to.getOutputStream();
                while ((len = is.read(buffer)) > 0) {
                    os.write(buffer, 0, len);
                    os.flush();   // Crucial for tail -f | head
                }
                os.close();
            } catch (IOException ignored) {}
        }).start();
    }

    // Wait a short time for head to finish
    for (Process p : processes) {
        try {
            if (p != processes.get(processes.size() - 1)) { // don't wait on tail -f
                p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
            }
        } catch (Exception ignored) {}
    }
}