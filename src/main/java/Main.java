import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Scanner;
import java.util.ArrayList;
import java.util.List;

public static void main(String[] args) throws Exception {
    Scanner sc = new Scanner(System.in);

    while (true) {
        System.out.print("$ ");
        System.out.flush();

        if (!sc.hasNextLine()) {
            break;
        }

        String input = sc.nextLine();

        List<String> argsList = parseArguments(input);

        if (argsList.isEmpty()) {
            continue;
        }

        String outputFile = null;

        for (int i = 0; i < argsList.size(); i++) {
            String s = argsList.get(i);

            if (s.equals(">") || s.equals("1>")) {
                if (i + 1 < argsList.size()) {
                    outputFile = argsList.get(i + 1);
                    argsList = new ArrayList<>(argsList.subList(0, i));
                }
                break;
            }
        }

        if (argsList.isEmpty()) {
            continue;
        }

        String cmd = argsList.get(0);

        if (cmd.equals("exit")) {
            break;
        }

        else if (cmd.equals("echo")) {
            StringBuilder sb = new StringBuilder();

            for (int i = 1; i < argsList.size(); i++) {
                if (i > 1) {
                    sb.append(" ");
                }
                sb.append(argsList.get(i));
            }

            if (outputFile == null) {
                System.out.println(sb.toString());
            } else {
                Files.writeString(
                        Paths.get(outputFile),
                        sb.toString() + System.lineSeparator());
            }
        }

        else if (cmd.equals("pwd")) {
            String out = currentWorkingDirectory.toString();

            if (outputFile == null) {
                System.out.println(out);
            } else {
                Files.writeString(
                        Paths.get(outputFile),
                        out + System.lineSeparator());
            }
        }

        else if (cmd.equals("cd")) {
            String originalTarget =
                    argsList.size() > 1 ? argsList.get(1) : "";
            String targetDir = originalTarget;

            String homeEnv = System.getenv("HOME");
            if (homeEnv == null) {
                homeEnv = System.getProperty("user.home");
            }

            if (targetDir.equals("~")) {
                targetDir = homeEnv;
            } else if (targetDir.startsWith("~/")) {
                targetDir = homeEnv + targetDir.substring(1);
            }

            Path targetPath = Paths.get(targetDir);
            Path resolvedPath;

            if (targetPath.isAbsolute()) {
                resolvedPath = targetPath.normalize();
            } else {
                resolvedPath =
                        currentWorkingDirectory.resolve(targetPath)
                                .normalize();
            }

            File dir = resolvedPath.toFile();

            if (dir.exists() && dir.isDirectory()) {
                currentWorkingDirectory = resolvedPath;
                System.setProperty(
                        "user.dir",
                        currentWorkingDirectory.toString());
            } else {
                System.out.println(
                        "cd: " + originalTarget
                                + ": No such file or directory");
            }
        }

        else if (cmd.equals("type")) {
            String typeCmd =
                    argsList.size() > 1 ? argsList.get(1) : "";

            String result;

            if (typeCmd.equals("echo")
                    || typeCmd.equals("type")
                    || typeCmd.equals("exit")
                    || typeCmd.equals("pwd")
                    || typeCmd.equals("cd")) {

                result = typeCmd + " is a shell builtin";
            } else {
                String foundPath = findExecutable(typeCmd);

                if (foundPath != null) {
                    result = typeCmd + " is " + foundPath;
                } else {
                    result = typeCmd + ": not found";
                }
            }

            if (outputFile == null) {
                System.out.println(result);
            } else {
                Files.writeString(
                        Paths.get(outputFile),
                        result + System.lineSeparator());
            }
        }

        else {
            String executablePath = findExecutable(cmd);

            if (executablePath != null) {
                ProcessBuilder pb =
                        new ProcessBuilder(argsList);

                pb.directory(currentWorkingDirectory.toFile());

                if (outputFile != null) {
                    pb.redirectOutput(
                            new File(outputFile));
                    pb.redirectError(
                            ProcessBuilder.Redirect.INHERIT);
                } else {
                    pb.inheritIO();
                }

                Process process = pb.start();
                process.waitFor();
            } else {
                System.out.println(
                        cmd + ": command not found");
            }
        }
    }
}
