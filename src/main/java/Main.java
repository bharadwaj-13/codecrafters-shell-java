import java.io.File;
import java.io.IOException;

public class Main {
    private static File currentDirectory =
            new File(System.getProperty("user.dir"));

    public static void main(String[] args) throws IOException {
        // Example usage
        handleCd("~");
        handleCd("../");
        handleCd("./");
        handleCd("tmp");
    }

    private static void handleCd(String path) throws IOException {
        File newDir;

        if (path.equals("~")) {
            newDir = new File(System.getenv("HOME"));
        } else {
            File file = new File(path);

            // Relative path
            if (!file.isAbsolute()) {
                newDir = new File(currentDirectory, path);
            } else {
                newDir = file;
            }
        }

        // Resolve ., .. etc.
        newDir = newDir.getCanonicalFile();

        if (newDir.exists() && newDir.isDirectory()) {
            currentDirectory = newDir;
            System.setProperty("user.dir", currentDirectory.getAbsolutePath());
        } else {
            System.out.println("cd: " + path + ": No such file or directory");
        }
    }
}