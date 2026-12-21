package com.example.autopalette.client.util;

import java.awt.Desktop;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import javax.swing.JFileChooser;
import javax.swing.filechooser.FileNameExtensionFilter;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;

public final class ImageFileHelper {
    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AutoPalette-FileDialog");
        t.setDaemon(true);
        return t;
    });

    private static final List<String> SUPPORTED_EXTENSIONS = List.of(".png", ".jpg", ".jpeg", ".bmp", ".gif");

    private ImageFileHelper() {
    }

    public static boolean isSupportedImage(File file) {
        if (file == null || !file.isFile()) return false;
        String lower = file.getName().toLowerCase(Locale.ROOT);
        for (String ext : SUPPORTED_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    public static boolean isSupportedImage(Path path) {
        return path != null && isSupportedImage(path.toFile());
    }

    /**
     * Case-insensitive natural alphanumeric comparator comparing embedded digit runs numerically
     * so {@code r1_c1.png < r1_c2.png < r1_c10.png < r2_c1.png}.
     */
    public static int naturalCompare(String a, String b) {
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        int ia = 0;
        int ib = 0;
        int la = a.length();
        int lb = b.length();
        while (ia < la && ib < lb) {
            char ca = a.charAt(ia);
            char cb = b.charAt(ib);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int sa = ia;
                while (ia < la && Character.isDigit(a.charAt(ia))) ia++;
                int sb = ib;
                while (ib < lb && Character.isDigit(b.charAt(ib))) ib++;
                // Strip leading zeros for numeric magnitude comparison
                int nza = sa;
                while (nza < ia - 1 && a.charAt(nza) == '0') nza++;
                int nzb = sb;
                while (nzb < ib - 1 && b.charAt(nzb) == '0') nzb++;
                int lenDiff = (ia - nza) - (ib - nzb);
                if (lenDiff != 0) {
                    return lenDiff;
                }
                for (int k = 0; k < (ia - nza); k++) {
                    int diff = a.charAt(nza + k) - b.charAt(nzb + k);
                    if (diff != 0) {
                        return diff;
                    }
                }
                // Tie-break by raw digit run length (e.g., "01" vs "1")
                int rawDiff = (ia - sa) - (ib - sb);
                if (rawDiff != 0) {
                    return rawDiff;
                }
            } else {
                int diff = Character.toLowerCase(ca) - Character.toLowerCase(cb);
                if (diff != 0) {
                    return diff;
                }
                ia++;
                ib++;
            }
        }
        return (la - ia) - (lb - ib);
    }

    /**
     * Lists entries inside a directory: folders first (natural alphanumeric),
     * then supported image files (natural alphanumeric).
     */
    public static List<Path> listDirectory(Path folder) {
        List<Path> dirs = new ArrayList<>();
        List<Path> images = new ArrayList<>();
        File[] files = folder.toFile().listFiles();
        if (files != null) {
            Arrays.sort(files, (f1, f2) -> naturalCompare(f1.getName(), f2.getName()));
            for (File f : files) {
                if (f.getName().startsWith(".")) continue;
                if (f.isDirectory()) {
                    dirs.add(f.toPath());
                } else if (isSupportedImage(f)) {
                    images.add(f.toPath());
                }
            }
        }
        List<Path> result = new ArrayList<>(dirs.size() + images.size());
        result.addAll(dirs);
        result.addAll(images);
        return result;
    }

    /**
     * Lists supported image files directly inside {@code folder} in natural alphanumeric order
     * (excluding subdirectories and hidden dotfiles).
     */
    public static List<Path> listImagesInFolder(Path folder) {
        List<Path> images = new ArrayList<>();
        if (folder == null || !Files.isDirectory(folder)) {
            return images;
        }
        File[] files = folder.toFile().listFiles();
        if (files != null) {
            Arrays.sort(files, (f1, f2) -> naturalCompare(f1.getName(), f2.getName()));
            for (File f : files) {
                if (f.getName().startsWith(".")) continue;
                if (f.isFile() && isSupportedImage(f)) {
                    images.add(f.toPath().toAbsolutePath().normalize());
                }
            }
        }
        return images;
    }

    /**
     * Safely resolves a relative subfolder path inside the images root,
     * preventing path traversal outside root.
     */
    public static Path resolveSafeSubfolder(Path root, String relative) {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        if (relative == null || relative.isBlank()) {
            return normalizedRoot;
        }
        Path candidate = normalizedRoot.resolve(relative).normalize();
        if (!candidate.startsWith(normalizedRoot) || !Files.isDirectory(candidate)) {
            return normalizedRoot;
        }
        return candidate;
    }

    public static String toRelativeString(Path root, Path target) {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path normalizedTarget = target.toAbsolutePath().normalize();
        if (!normalizedTarget.startsWith(normalizedRoot) || normalizedTarget.equals(normalizedRoot)) {
            return "";
        }
        return normalizedRoot.relativize(normalizedTarget).toString().replace('\\', '/');
    }

    /**
     * Copies an external image file into the target directory, deduplicating filename if needed.
     */
    public static Path copyImageIntoDirectory(Path sourceFile, Path targetDir) throws IOException {
        if (!Files.isRegularFile(sourceFile)) {
            throw new IOException("File does not exist: " + sourceFile);
        }
        if (ImageIO.read(sourceFile.toFile()) == null) {
            throw new IOException("Unsupported or unreadable image format.");
        }
        Files.createDirectories(targetDir);
        String originalName = sourceFile.getFileName().toString();
        String baseName = originalName;
        String ext = ".png";
        int dot = originalName.lastIndexOf('.');
        if (dot > 0) {
            baseName = originalName.substring(0, dot);
            ext = originalName.substring(dot).toLowerCase(Locale.ROOT);
        }
        String safeBase = ImageSplitter.sanitizeFolderName(baseName, "image");
        Path dest = targetDir.resolve(safeBase + ext);
        // If user picks a file that is already in the target directory, return it directly
        if (sourceFile.toAbsolutePath().normalize().equals(dest.toAbsolutePath().normalize())) {
            return dest;
        }
        int suffix = 1;
        while (Files.exists(dest) && suffix < 1000) {
            dest = targetDir.resolve(safeBase + "_" + suffix + ext);
            suffix++;
        }
        Files.copy(sourceFile, dest, StandardCopyOption.REPLACE_EXISTING);
        return dest;
    }

    /**
     * Opens a native OS file chooser asynchronously and invokes {@code callback} on the Minecraft client thread.
     * Callback receives the chosen {@link Path}, or null if cancelled / unavailable.
     */
    public static void chooseImageAsync(String title, Consumer<Path> callback, Consumer<String> errorCallback) {
        IO_EXECUTOR.submit(() -> {
            Path chosen = null;
            String error = null;
            try {
                chosen = openNativeFileDialog(title);
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : "Could not open file dialog.";
            }
            Path finalChosen = chosen;
            String finalError = error;
            Minecraft.getInstance().execute(() -> {
                if (finalError != null && errorCallback != null) {
                    errorCallback.accept(finalError);
                } else {
                    callback.accept(finalChosen);
                }
            });
        });
    }

    private static Path openNativeFileDialog(String title) throws IOException {
        Util.OS os = Util.getPlatform();
        if (os == Util.OS.WINDOWS) {
            String psScript = "Add-Type -AssemblyName System.Windows.Forms; "
                    + "$d = New-Object System.Windows.Forms.OpenFileDialog; "
                    + "$d.Title = '" + title.replace("'", "''") + "'; "
                    + "$d.Filter = 'Images (*.png;*.jpg;*.jpeg;*.bmp;*.gif)|*.png;*.jpg;*.jpeg;*.bmp;*.gif|All Files (*.*)|*.*'; "
                    + "if ($d.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { [Console]::Out.Write($d.FileName) }";
            String out = runProcessCapture("powershell", "-NoProfile", "-STA", "-Command", psScript);
            return out.isBlank() ? null : Path.of(out.trim());
        }
        if (os == Util.OS.OSX) {
            String script = "POSIX path of (choose file with prompt \"" + title.replace("\"", "\\\"")
                    + "\" of type {\"public.png\", \"public.jpeg\", \"com.microsoft.bmp\", \"com.compuserve.gif\"})";
            String out = runProcessCapture("osascript", "-e", script);
            return out.isBlank() ? null : Path.of(out.trim());
        }
        if (os == Util.OS.LINUX || os == Util.OS.SOLARIS) {
            if (isCommandAvailable("zenity")) {
                String out = runProcessCapture(
                        "zenity", "--file-selection",
                        "--title=" + title,
                        "--file-filter=Images | *.png *.PNG *.jpg *.JPG *.jpeg *.JPEG *.bmp *.BMP *.gif *.GIF"
                );
                return out.isBlank() ? null : Path.of(out.trim());
            }
            if (isCommandAvailable("kdialog")) {
                String out = runProcessCapture(
                        "kdialog", "--getopenfilename", System.getProperty("user.home"),
                        "*.png *.jpg *.jpeg *.bmp *.gif|Images"
                );
                return out.isBlank() ? null : Path.of(out.trim());
            }
        }
        // Swing fallback for desktop JVMs without zenity/kdialog
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle(title);
            chooser.setFileFilter(new FileNameExtensionFilter("Images (PNG, JPG, BMP, GIF)", "png", "jpg", "jpeg", "bmp", "gif"));
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
                return chooser.getSelectedFile().toPath();
            }
            return null;
        }
        throw new IOException("No file picker found. Paste a file path or drop images into config/autopalette/images.");
    }

    private static boolean isCommandAvailable(String cmd) {
        try {
            Process p = new ProcessBuilder("which", cmd).redirectErrorStream(true).start();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static String runProcessCapture(String... command) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(false);
        Process proc = pb.start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
        }
        try {
            int exit = proc.waitFor();
            if (exit != 0) {
                return "";
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        }
        return sb.toString();
    }

    public static void openFolderInOs(Path folder) {
        try {
            Files.createDirectories(folder);
            Util.OS os = Util.getPlatform();
            if (os == Util.OS.WINDOWS) {
                new ProcessBuilder("explorer.exe", folder.toAbsolutePath().toString()).start();
            } else if (os == Util.OS.OSX) {
                new ProcessBuilder("open", folder.toAbsolutePath().toString()).start();
            } else if (isCommandAvailable("xdg-open")) {
                new ProcessBuilder("xdg-open", folder.toAbsolutePath().toString()).start();
            } else if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(folder.toFile());
            }
        } catch (Exception e) {
            System.err.println("[AutoPalette] Could not open folder " + folder + ": " + e.getMessage());
        }
    }
}
