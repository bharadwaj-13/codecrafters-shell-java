import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class Main {
    static class Job {
        int id;
        long pid;
        String commandLine;
        Process process;
        String status;

        Job(int id, long pid, String commandLine, Process process) {
            this.id = id;
            this.pid = pid;
            this.commandLine = commandLine;
            this.process = process;
            this.status = "Running";
        }
    }

    private static final ConcurrentHashMap<Integer, Job> activeJobs = new ConcurrentHashMap<>();

    public static void main(String[] args) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));

        while (true) {
            checkBackgroundJobs(false, System.out);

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

            List<String> argsList = parseArguments(input);
            if (argsList.isEmpty()) {
                continue;
            }

            boolean isBackground = false;
            if (argsList.get(argsList.size() - 1).equals("&")) {
                isBackground = true;
                argsList.remove(argsList.size() - 1);
            }
            
            String redirectStdoutFile = null;
            String redirectStderrFile = null;
            boolean appendStdout = false;
            boolean appendStderr = false;
            int redirectIndex = -1;

            for (int i = 0; i < argsList.size(); i++) {
                String token = argsList.get(i);
                if (token.equals(">") || token.equals("1>")) {
                    if (i + 1 < argsList.size()) {
                        redirectStdoutFile = argsList.get(i + 1);
                        appendStdout = false;
                        redirectIndex = i;
                        break;
                    }
                } else if (token.equals(">>") || token.equals("1>>")) {
                    if (i + 1 < argsList.size()) {
                        redirectStdoutFile = argsList.get(i + 1);
                        appendStdout = true;
                        redirectIndex = i;
                        break;
                    }
                } else if (token.equals("2>")) {
                    if (i + 1 < argsList.size()) {
                        redirectStderrFile = argsList.get(i + 1);
                        redirectIndex = i;
                        break;
                    }
                } else if (token.equals("2>>")) {
                    if (i + 1 < argsList.size()) {
                        redirectStderrFile = argsList.get(i + 1);
                        appendStderr = true;
                        redirectIndex = i;
                        break;
                    }
                }
            }

            List<String> cmdArgs = new ArrayList<>(argsList);
            if (redirectIndex != -1) {
                cmdArgs.remove(redirectIndex + 1);
                cmdArgs.remove(redirectIndex);
            }

            if (cmdArgs.isEmpty()) {
                continue;
            }

            // --- PIPELINE HANDLING (UPDATED FOR BUILT-INS) ---
            List<List<String>> pipelineArgs = new ArrayList<>();
            List<String> currentPipeArg = new ArrayList<>();
            for (String arg : cmdArgs) {
                if (arg.equals("|")) {
                    pipelineArgs.add(currentPipeArg);
                    currentPipeArg = new ArrayList<>();
                } else {
                    currentPipeArg.add(arg);
                }
            }
            pipelineArgs.add(currentPipeArg);

            if (pipelineArgs.size() > 1) {
                List<ProcessBuilder> builders = new ArrayList<>();
                boolean valid = true;
                
                for (int i = 0; i < pipelineArgs.size(); i++) {
                    List<String> pArgs = pipelineArgs.get(i);
                    if (pArgs.isEmpty()) {
                        valid = false;
                        break;
                    }
                    
                    String cmdName = pArgs.get(0);
                    ProcessBuilder pb;
                    
                    // Check if it's a built-in or if we can handle it via an external proxy process
                    if (cmdName.equals("echo")) {
                        // Reconstruct echo command safely
                        StringBuilder sb = new StringBuilder();
                        for (int j = 1; j < pArgs.size(); j++) {
                            sb.append(pArgs.get(j));
                            if (j < pArgs.size() - 1) sb.append(" ");
                        }
                        pb = new ProcessBuilder("sh", "-c", "echo " + sb.toString());
                    } else if (cmdName.equals("type")) {
                        String targetCmd = pArgs.size() > 1 ? pArgs.get(1) : "";
                        String typeResult;
                        if (targetCmd.equals("echo") || targetCmd.equals("exit") || targetCmd.equals("type") || targetCmd.equals("pwd") || targetCmd.equals("cd") || targetCmd.equals("jobs")) {
                            typeResult = targetCmd + " is a shell builtin";
                        } else {
                            String executablePath = getExecutablePath(targetCmd);
                            if (executablePath != null) {
                                typeResult = targetCmd + " is " + executablePath;
                            } else {
                                typeResult = targetCmd + ": not found";
                            }
                        }
                        pb = new ProcessBuilder("sh", "-c", "echo \"" + typeResult + "\"");
                    } else if (cmdName.equals("pwd")) {
                        pb = new ProcessBuilder("sh", "-c", "pwd");
                    } else {
                        // Standard external command routing
                        String exe = getExecutablePath(cmdName);
                        if (exe == null) {
                            System.err.println(cmdName + ": command not found");
                            valid = false;
                            break;
                        }
                        pb = new ProcessBuilder(pArgs);
                    }
                    
                    pb.directory(new File(System.getProperty("user.dir")));
                    
                    if (i == pipelineArgs.size() - 1) {
                        if (redirectStdoutFile != null) {
                            if (appendStdout) pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(redirectStdoutFile)));
                            else pb.redirectOutput(new File(redirectStdoutFile));
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }
                        
                        if (redirectStderrFile != null) {
                            if (appendStderr) pb.redirectError(ProcessBuilder.Redirect.appendTo(new File(redirectStderrFile)));
                            else pb.redirectError(new File(redirectStderrFile));
                        } else {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }
                    } else {
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                    }
                    builders.add(pb);
                }
                
                if (valid) {
                    try {
                        List<Process> processes = ProcessBuilder.startPipeline(builders);
                        Process lastProcess = processes.get(processes.size() - 1);
                        
                        if (isBackground) {
                            int id = 1;
                            if (!activeJobs.isEmpty()) {
                                id = Collections.max(activeJobs.keySet()) + 1;
                            }
                            long pid = lastProcess.pid();
                            System.out.println("[" + id + "] " + pid);
                            System.out.flush();
                            
                            activeJobs.put(id, new Job(id, pid, input, lastProcess));
                        } else {
                            lastProcess.waitFor();
                        }
                    } catch (Exception e) {
                        System.err.println("Pipeline error: " + e.getMessage());
                    }
                }
                continue;
            }
            // --------------------------------------------------

            String command = cmdArgs.get(0);
            PrintStream originalOut = System.out;
            PrintStream originalErr = System.err;
            PrintStream fileOut = null;
            PrintStream fileErr = null;
            
            if (redirectStdoutFile != null) {
                File file = new File(redirectStdoutFile);
                if (file.getParentFile() != null) file.getParentFile().mkdirs();
                fileOut = new PrintStream(new FileOutputStream(file, appendStdout));
            }

            if (redirectStderrFile != null) {
                File file = new File(redirectStderrFile);
                if (file.getParentFile() != null) file.getParentFile().mkdirs();
                fileErr = new PrintStream(new FileOutputStream(file, appendStderr));
            }

            // 1. Handle "exit"
            if (command.equals("exit")) {
                if (fileOut != null) fileOut.close();
                if (fileErr != null) fileErr.close();
                break; 
            } 
            // 2. Handle "jobs" Builtin
            else if (command.equals("jobs")) {
                PrintStream targetOut = (fileOut != null) ? fileOut : System.out;
                checkBackgroundJobs(true, targetOut);
            }
            // 3. Handle "echo"
            else if (command.equals("echo")) {
                if (fileOut != null) System.setOut(fileOut);
                if (fileErr != null) System.setErr(fileErr);
                
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i < cmdArgs.size(); i++) {
                    sb.append(cmdArgs.get(i));
                    if (i < cmdArgs.size() - 1) sb.append(" ");
                }
                System.out.println(sb.toString());
                
                System.setOut(originalOut);
                System.setErr(originalErr);
            } 
            // 4. Handle "pwd"
            else if (command.equals("pwd")) {
                if (fileOut != null) System.setOut(fileOut);
                if (fileErr != null) System.setErr(fileErr);
                System.out.println(System.getProperty("user.dir"));
                System.setOut(originalOut);
                System.setErr(originalErr);
            }
            // 5. Handle "cd"
            else if (command.equals("cd")) {
                if (fileErr != null) System.setErr(fileErr);
                String targetPath = cmdArgs.get(1);
                String currentDirPath = System.getProperty("user.dir");
                
                File targetDir;
                if (targetPath.equals("~")) {
                    targetDir = new File(System.getenv("HOME"));
                } else if (targetPath.startsWith("~" + File.separator)) {
                    targetDir = new File(System.getenv("HOME"), targetPath.substring(2));
                } else if (targetPath.startsWith("/")) {
                    targetDir = new File(targetPath);
                } else {
                    targetDir = new File(currentDirPath, targetPath);
                }
                
                try {
                    File canonicalDir = targetDir.getCanonicalFile();
                    if (canonicalDir.exists() && canonicalDir.isDirectory()) {
                        System.setProperty("user.dir", canonicalDir.getAbsolutePath());
                    } else {
                        System.err.println("cd: " + targetPath + ": No such file or directory");
                    }
                } catch (Exception e) {
                    System.err.println("cd: " + targetPath + ": No such file or directory");
                }
                System.setErr(originalErr);
            }
            // 6. Handle "type"
            else if (command.equals("type")) {
                if (fileOut != null) System.setOut(fileOut);
                if (fileErr != null) System.setErr(fileErr);
                
                String cmd = cmdArgs.get(1);
                if (cmd.equals("echo") || cmd.equals("exit") || cmd.equals("type") || cmd.equals("pwd") || cmd.equals("cd") || cmd.equals("jobs")) {
                    System.out.println(cmd + " is a shell builtin");
                } else {
                    String executablePath = getExecutablePath(cmd);
                    if (executablePath != null) {
                        System.out.println(cmd + " is " + executablePath);
                    } else {
                        System.out.println(cmd + ": not found");
                    }
                }
                
                System.setOut(originalOut);
                System.setErr(originalErr);
            } 
            // 7. Handle External Programs
            else {
                String executablePath = getExecutablePath(command);
                if (executablePath != null) {
                    ProcessBuilder pb = new ProcessBuilder(cmdArgs);
                    pb.directory(new File(System.getProperty("user.dir")));
                    
                    if (redirectStdoutFile != null) {
                        if (appendStdout) {
                            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(redirectStdoutFile)));
                        } else {
                            pb.redirectOutput(new File(redirectStdoutFile));
                        }
                    } else {
                        pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                    }

                    if (redirectStderrFile != null) {
                        if (appendStderr) {
                            pb.redirectError(ProcessBuilder.Redirect.appendTo(new File(redirectStderrFile)));
                        } else {
                            pb.redirectError(new File(redirectStderrFile));
                        }
                    } else {
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                    }
                    
                    Process process = pb.start();
                    
                    if (isBackground) {
                        int id = 1;
                        if (!activeJobs.isEmpty()) {
                            id = Collections.max(activeJobs.keySet()) + 1;
                        }

                        long pid = process.pid();
                        System.out.println("[" + id + "] " + pid);
                        System.out.flush();
                        
                        activeJobs.put(id, new Job(id, pid, input, process));
                    } else {
                        process.waitFor();
                    }
                } else {
                    if (fileErr != null) System.setErr(fileErr);
                    System.err.println(command + ": command not found");
                    System.setErr(originalErr);
                }
            }

            if (fileOut != null) fileOut.close();
            if (fileErr != null) fileErr.close();
        }
    }

    private static void checkBackgroundJobs(boolean isJobsCommand, PrintStream out) {
        List<Integer> sortedJobIds = new ArrayList<>(activeJobs.keySet());
        Collections.sort(sortedJobIds);
        int totalJobs = sortedJobIds.size();
        List<Integer> toRemove = new ArrayList<>();

        for (int i = 0; i < totalJobs; i++) {
            int id = sortedJobIds.get(i);
            Job job = activeJobs.get(id);

            if (job.process.isAlive()) {
                try {
                    job.process.waitFor(20, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    // ignore
                }
            }

            boolean justFinished = false;
            if (!job.process.isAlive()) {
                job.status = "Done";
                justFinished = true;
            }

            if (isJobsCommand || justFinished) {
                char marker = ' ';
                if (i == totalJobs - 1) {
                    marker = '+';
                } else if (i == totalJobs - 2) {
                    marker = '-';
                }

                String paddedStatus = String.format("%-24s", job.status);

                String displayCmd = job.commandLine;
                if (job.status.equals("Done") && displayCmd.endsWith(" &")) {
                    displayCmd = displayCmd.substring(0, displayCmd.length() - 2);
                }

                out.println("[" + job.id + "]" + marker + "  " + paddedStatus + displayCmd);
            }

            if (job.status.equals("Done")) {
                toRemove.add(id);
            }
        }

        for (int id : toRemove) {
            activeJobs.remove(id);
        }
    }

    private static List<String> parseArguments(String input) {
        List<String> result = new ArrayList<>();
        StringBuilder currentArg = new StringBuilder();
        
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;
        boolean escaped = false; 
        boolean hasContent = false; 

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (escaped) {
                currentArg.append(c);
                hasContent = true;
                escaped = false;
            } else if (c == '\\' && !inSingleQuotes) {
                if (inDoubleQuotes) {
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);
                        if (next == '"' || next == '\\' || next == '$' || next == '`') {
                            escaped = true;
                        } else {
                            currentArg.append(c);
                            hasContent = true;
                        }
                    } else {
                        currentArg.append(c);
                        hasContent = true;
                    }
                } else {
                    escaped = true;
                }
            } else if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                hasContent = true;
            } else if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                hasContent = true;
            } else if (c == '|' && !inSingleQuotes && !inDoubleQuotes) {
                if (currentArg.length() > 0 || hasContent) {
                    result.add(currentArg.toString());
                    currentArg.setLength(0);
                    hasContent = false;
                }
                result.add("|");
            } else if (c == ' ' && !inSingleQuotes && !inDoubleQuotes) {
                if (currentArg.length() > 0 || hasContent) {
                    result.add(currentArg.toString());
                    currentArg.setLength(0);
                    hasContent = false;
                }
            } else {
                currentArg.append(c);
            }
        }

        if (currentArg.length() > 0 || hasContent) {
            result.add(currentArg.toString());
        }

        return result;
    }

    private static String getExecutablePath(String cmd) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            String[] directories = pathEnv.split(File.pathSeparator);
            for (String directory : directories) {
                File file = new File(directory, cmd);
                if (file.exists() && file.canExecute()) {
                    return file.getAbsolutePath();
                }
            }
        }
        return null;
    }
}