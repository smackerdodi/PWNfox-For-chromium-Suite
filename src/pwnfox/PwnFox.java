package pwnfox;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Frame;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.swing.BorderFactory;
import javax.swing.InputVerifier;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

import opensuite.core.HttpMessage;
import opensuite.core.LogEntry;
import opensuite.core.MessageStore;
import opensuite.core.SuiteContext;
import opensuite.core.ToolModule;

public class PwnFox implements ToolModule {

    record ColorDef(String name, Color color) {
        String cap() { return Character.toUpperCase(name.charAt(0)) + name.substring(1); }
        String rgb() { return color.getRed() + "," + color.getGreen() + "," + color.getBlue(); }
    }

    static final List<ColorDef> COLORS = List.of(
            new ColorDef("blue", new Color(59, 173, 255)),
            new ColorDef("cyan", new Color(42, 199, 154)),
            new ColorDef("green", new Color(81, 205, 0)),
            new ColorDef("yellow", new Color(252, 203, 0)),
            new ColorDef("orange", new Color(255, 160, 25)),
            new ColorDef("red", new Color(255, 98, 79)),
            new ColorDef("pink", new Color(255, 75, 218)),
            new ColorDef("magenta", new Color(176, 115, 241)));

    static final String HEADER = "x-pwnfox-color:";

    private SuiteContext ctx;
    private Thread exitHook;
    private PwnPanel panel;

    private final MessageStore.Listener storeListener = new MessageStore.Listener() {
        @Override public void entryAdded(LogEntry entry) { annotate(entry); }
        @Override public void entryUpdated(LogEntry entry) {}
    };

    @Override public String name() { return "pwnfox for chromium"; }

    @Override public void init(SuiteContext ctx) {
        this.ctx = ctx;
        if (ctx.store() != null) ctx.store().addListener(storeListener);
        exitHook = new Thread(Browser::stopAll, "pwnfox-exit");
        Runtime.getRuntime().addShutdownHook(exitHook);
        try {
            if (get("pwnfox.browserpath") == null) {
                String found = locateBrowser(ctx);
                if (found != null) ctx.settings().set("pwnfox.browserpath", found);
            }
            if (get("pwnfox.profilesdir") == null) {
                Path dir = Paths.get(System.getProperty("user.home"), ".PwnChromiumData");
                Files.createDirectories(dir);
                ctx.settings().set("pwnfox.profilesdir", dir.toString());
            }
        } catch (Exception e) {
            ctx.alert(name(), "error loading preferences: " + e);
        }
    }

    @Override public void shutdown() {
        Browser.stopAll();
        try {
            if (exitHook != null) Runtime.getRuntime().removeShutdownHook(exitHook);
        } catch (IllegalStateException ignored) {
        }
        if (ctx != null && ctx.store() != null) ctx.store().removeListener(storeListener);
    }

    @Override public ToolModule.Tab[] tabs() {
        panel = new PwnPanel();
        return new Tab[]{ new Tab(name(), panel) };
    }

    private void annotate(LogEntry entry) {
        if (entry == null) return;
        try {
            HttpMessage request = entry.request();
            if (request == null && entry.offloaded()) request = entry.materialise().request();
            String color = headerColor(request);
            if (color == null) return;
            entry.setHighlight(color);
            if (ctx != null && ctx.store() != null) ctx.store().updated(entry);
        } catch (Exception ignored) {
        }
    }

    static String headerColor(HttpMessage request) {
        if (request == null) return null;
        for (String line : request.headerLines()) {
            String low = line.toLowerCase(Locale.ROOT);
            if (!low.startsWith(HEADER)) continue;
            String value = line.substring(line.indexOf(':') + 1).strip().toLowerCase(Locale.ROOT);
            for (ColorDef c : COLORS) if (c.name().equals(value)) return c.name();
            return null;
        }
        return null;
    }

    static String locateBrowser(SuiteContext ctx) {
        try {
            String known = ctx == null ? null : ctx.browserBinary();
            if (known != null && !known.isBlank() && Files.isRegularFile(Paths.get(known)))
                return known;
        } catch (Exception ignored) {
        }
        try {
            Class<?> c = Class.forName("opensuite.proxy.EmbeddedBrowser");
            var m = c.getDeclaredMethod("findBinary");
            m.setAccessible(true);
            if (m.invoke(null) instanceof String found && !found.isBlank()) return found;
        } catch (Exception ignored) {
        }
        return null;
    }

    String get(String key) {
        return ctx == null ? null : ctx.settings().get(key, null);
    }

    String profileName(String color) {
        String stored = get("pwnfox.profiles." + color.toLowerCase(Locale.ROOT));
        return stored == null || stored.isBlank() ? capOf(color) : stored;
    }

    void setProfileName(String color, String value) {
        ctx.settings().set("pwnfox.profiles." + color.toLowerCase(Locale.ROOT), value);
    }

    static String capOf(String color) {
        String low = color.toLowerCase(Locale.ROOT);
        for (ColorDef c : COLORS) if (c.name().equals(low)) return c.cap();
        return color;
    }

    static ColorDef colorOf(String name) {
        String low = name.toLowerCase(Locale.ROOT);
        for (ColorDef c : COLORS) if (c.name().equals(low)) return c;
        return null;
    }

    static boolean isDirValid(String directory) {
        return directory != null && !directory.isEmpty() && Files.isDirectory(Paths.get(directory));
    }

    static boolean isChromiumExecutableValid(String path) {
        return path != null && !path.isEmpty() && versionOf(path) != null;
    }

    /**
     * What the browser at {@code path} answers to {@code --version}, or null when
     * the path is not an executable Chromium-based browser. The answer is what
     * tells a branded Google Chrome from Chromium, which is what decides whether
     * the extensions this tool loads are honoured.
     */
    static String versionOf(String path) {
        if (path == null || path.isEmpty()) return null;
        try {
            Path exe = Paths.get(path);
            if (!Files.isRegularFile(exe) || !Files.isExecutable(exe)) return null;
            String name = exe.getFileName().toString().toLowerCase(Locale.ROOT);
            if (!name.contains("chrom") && !name.contains("burp browser")) return null;
            String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
            if (os.contains("win")) return name;
            Process process = new ProcessBuilder(exe.toString(), "--version").redirectErrorStream(true).start();
            process.getOutputStream().close();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            String low = out.toLowerCase(Locale.ROOT);
            return low.contains("chrom") || low.contains("burp browser") ? out : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * A warning to show when the browser ignores {@code --load-extension}, or null
     * when it honours it. Branded Google Chrome builds stopped loading unpacked
     * extensions from the command line in Chrome 137: the flag is a no-op there,
     * so the color header, the proxy settings editor and the theme never load and
     * nothing the tool is for works. Chromium and Chrome for Testing still honour it.
     */
    static String loadExtensionWarning(String path) {
        String version = versionOf(path);
        if (version == null) return null;
        String low = version.toLowerCase(Locale.ROOT);
        if (!low.startsWith("google chrome") || low.contains("for testing")) return null;
        int major = majorVersion(version);
        if (major < 137) return null;
        return "this is Google Chrome " + major + ", which ignores --load-extension: the color header, "
                + "the proxy settings editor and the theme will not load in it, so nothing this tool adds to the "
                + "browser works. Point the browser path at Chromium, Chrome for Testing, or the suite's own "
                + "browser (locate suite browser) instead.";
    }

    /** The first number in a version line, or -1 when it has none. */
    static int majorVersion(String versionLine) {
        for (String word : versionLine.split("\\s+")) {
            int dot = word.indexOf('.');
            String head = dot < 0 ? word : word.substring(0, dot);
            if (head.isEmpty()) continue;
            boolean digits = true;
            for (int i = 0; i < head.length(); i++) if (!Character.isDigit(head.charAt(i))) { digits = false; break; }
            if (digits) return Integer.parseInt(head);
        }
        return -1;
    }

    /** Why the browser at {@code path} cannot be launched, or null when it can. */
    static String browserPathProblem(String path) {
        if (path == null || path.isBlank()) return "no browser executable is set";
        if (versionOf(path) == null) return "the browser executable is missing, is not executable, or does not answer --version as a Chromium-based browser";
        return null;
    }

    /** Why the profile directory at {@code path} cannot be used, or null when it can. */
    static String profileDirProblem(String path) {
        if (path == null || path.isBlank()) return "no profile data directory is set";
        if (!Files.isDirectory(Paths.get(path))) return "the profile data directory does not exist or is not a directory";
        if (!Files.isWritable(Paths.get(path))) return "the profile data directory is not writable";
        return null;
    }

    final class PwnPanel extends JPanel {
        private final JTextField exePath = new JTextField();
        private final JTextField profilesPath = new JTextField();
        private final JPanel grid = new JPanel(new GridBagLayout());
        private final Map<String, JButton> buttons = new LinkedHashMap<>();
        private JTextField inlineEditor;
        private JButton inlineButton;

        PwnPanel() {
            setLayout(new BorderLayout(20, 20));
            setBorder(BorderFactory.createEmptyBorder(30, 30, 30, 30));

            JLabel title = new JLabel("PwnChromium Profiles");
            title.setFont(title.getFont().deriveFont(Font.BOLD, 22f));
            String modifierKey = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("mac") ? "\u2318" : "Ctrl";
            JLabel help = new JLabel(modifierKey + " + Click to edit button names");
            JButton reset = new JButton("reset profile names");
            reset.addActionListener(e -> resetNames());
            JPanel head = new JPanel(new BorderLayout(10, 10));
            head.add(title, BorderLayout.NORTH);
            head.add(help, BorderLayout.CENTER);
            head.add(reset, BorderLayout.EAST);

            for (int i = 0; i < COLORS.size(); i++) {
                ColorDef c = COLORS.get(i);
                JButton button = new JButton();
                button.setName(c.cap());
                button.setText(profileName(c.cap()));
                button.setBackground(c.color());
                button.setForeground(Color.WHITE);
                button.setFont(button.getFont().deriveFont(Font.BOLD, 16f));
                button.setFocusPainted(false);
                button.setOpaque(true);
                button.setBorderPainted(true);
                button.setPreferredSize(new Dimension(100, 100));
                button.addActionListener(e -> clicked(e));
                GridBagConstraints g = new GridBagConstraints();
                g.gridx = i % 4;
                g.gridy = i / 4;
                g.fill = GridBagConstraints.BOTH;
                g.weightx = 1;
                g.weighty = 1;
                g.insets = new Insets(4, 4, 4, 4);
                grid.add(button, g);
                buttons.put(c.cap(), button);
            }

            JPanel settings = new JPanel(new GridBagLayout());
            GridBagConstraints g = new GridBagConstraints();
            g.gridx = 0;
            g.gridy = 0;
            g.anchor = GridBagConstraints.WEST;
            JLabel settingsTitle = new JLabel("Settings");
            settingsTitle.setFont(settingsTitle.getFont().deriveFont(Font.BOLD, 22f));
            settings.add(settingsTitle, g);

            g.gridy++;
            settings.add(new JLabel("Path to the browser executable"), g);
            g.gridy++;
            GridBagConstraints row1 = new GridBagConstraints();
            row1.gridx = 0;
            row1.gridy = g.gridy;
            row1.fill = GridBagConstraints.HORIZONTAL;
            row1.weightx = 1;
            settings.add(exePath, row1);
            GridBagConstraints b1 = new GridBagConstraints();
            b1.gridx = 1;
            b1.gridy = g.gridy;
            b1.insets = new Insets(0, 5, 0, 0);
            JButton chooseExe = new JButton("choose...");
            chooseExe.addActionListener(e -> choosePath(exePath, JFileChooser.FILES_ONLY));
            settings.add(chooseExe, b1);
            GridBagConstraints b2 = new GridBagConstraints();
            b2.gridx = 2;
            b2.gridy = g.gridy;
            b2.insets = new Insets(0, 5, 0, 0);
            JButton locate = new JButton("locate suite browser");
            locate.addActionListener(e -> locateSuiteBrowser(locate));
            settings.add(locate, b2);

            g.gridy++;
            settings.add(new JLabel("Path to the PwnFox For Chromium profile data directory"), g);
            g.gridy++;
            GridBagConstraints row2 = new GridBagConstraints();
            row2.gridx = 0;
            row2.gridy = g.gridy;
            row2.fill = GridBagConstraints.HORIZONTAL;
            row2.weightx = 1;
            settings.add(profilesPath, row2);
            GridBagConstraints b3 = new GridBagConstraints();
            b3.gridx = 1;
            b3.gridy = g.gridy;
            b3.insets = new Insets(0, 5, 0, 0);
            JButton chooseDir = new JButton("choose...");
            chooseDir.addActionListener(e -> choosePath(profilesPath, JFileChooser.DIRECTORIES_ONLY));
            settings.add(chooseDir, b3);
            g.gridy++;
            GridBagConstraints filler = new GridBagConstraints();
            filler.gridx = 0;
            filler.gridy = g.gridy;
            filler.weighty = 1;
            settings.add(new JPanel(), filler);

            String savedExe = get("pwnfox.browserpath");
            if (savedExe != null) exePath.setText(savedExe);
            String savedProfiles = get("pwnfox.profilesdir");
            if (savedProfiles != null) profilesPath.setText(savedProfiles);
            exePath.setInputVerifier(new Verifier(PwnFox::isChromiumExecutableValid));
            profilesPath.setInputVerifier(new Verifier(PwnFox::isDirValid));
            exePath.addActionListener(e -> saveIfValid(exePath, "pwnfox.browserpath"));
            profilesPath.addActionListener(e -> saveIfValid(profilesPath, "pwnfox.profilesdir"));

            add(head, BorderLayout.NORTH);
            add(grid, BorderLayout.CENTER);
            add(settings, BorderLayout.SOUTH);
        }

        private void clicked(ActionEvent e) {
            JButton button = (JButton) e.getSource();
            boolean renameKey = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("mac")
                    ? (e.getModifiers() & ActionEvent.META_MASK) != 0
                    : (e.getModifiers() & ActionEvent.CTRL_MASK) != 0;
            if (renameKey) startRename(button);
            else launch(button);
        }

        private void startRename(JButton button) {
            if (inlineEditor != null) return;
            inlineButton = button;
            inlineEditor = new JTextField(button.getText());
            inlineEditor.setFont(button.getFont());
            inlineEditor.setForeground(button.getForeground());
            inlineEditor.setBackground(button.getBackground());
            inlineEditor.setBorder(button.getBorder());
            inlineEditor.setHorizontalAlignment(JTextField.CENTER);
            inlineEditor.addActionListener(ev -> finishRename());
            inlineEditor.addFocusListener(new FocusAdapter() {
                @Override public void focusLost(FocusEvent ev) { finishRename(); }
            });
            swap(button, inlineEditor);
            SwingUtilities.invokeLater(() -> {
                inlineEditor.requestFocusInWindow();
                inlineEditor.selectAll();
            });
        }

        private void finishRename() {
            if (inlineEditor == null || inlineButton == null) return;
            String text = inlineEditor.getText().strip();
            if (!text.isEmpty()) {
                inlineButton.setText(text);
                setProfileName(inlineButton.getName(), text);
            }
            swap(inlineEditor, inlineButton);
            inlineEditor = null;
            inlineButton = null;
        }

        private void swap(JComponent oldComponent, JComponent newComponent) {
            GridBagConstraints constraints = ((GridBagLayout) grid.getLayout()).getConstraints(oldComponent);
            grid.remove(oldComponent);
            grid.add(newComponent, constraints);
            grid.revalidate();
            grid.repaint();
        }

        private void launch(JButton button) {
            String exe = exePath.getText();
            String profiles = profilesPath.getText();
            verifyAsync(exePath, exeValid -> {
                if (!exeValid) { refuse("PwnChromium cannot be launched: " + browserPathProblem(exe) + ".\n" + exe); return; }
                verifyAsync(profilesPath, profilesValid -> {
                    if (!profilesValid) { refuse("PwnChromium cannot be launched: " + profileDirProblem(profiles) + ".\n" + profiles); return; }
                    String color = button.getName();
                    String profile = profileName(color);
                    try {
                        Process process = Browser.start(exe, profiles, color.toLowerCase(Locale.ROOT), profile, ctx);
                        ctx.alert(name(), "PwnChromium " + color + " started with PID: " + process.pid());
                        String warning = loadExtensionWarning(exe);
                        if (warning != null) ctx.alert(name(), color + ": " + warning);
                    } catch (Exception ex) {
                        refuse("PwnChromium " + color + " did not start: " + ex + "\n" + exe);
                    }
                });
            });
        }

        /** Says why nothing was launched, in the window and in the suite's event log. */
        private void refuse(String message) {
            if (ctx != null) ctx.alert(name(), message);
            JOptionPane.showMessageDialog(frame(), message, name(), JOptionPane.ERROR_MESSAGE);
        }

        private void locateSuiteBrowser(JButton button) {
            button.setEnabled(false);
            new SwingWorker<String, Void>() {
                @Override protected String doInBackground() { return locateBrowser(ctx); }

                @Override protected void done() {
                    button.setEnabled(true);
                    try {
                        String found = get();
                        if (found == null) throw new Exception("no browser found");
                        ctx.settings().set("pwnfox.browserpath", found);
                        exePath.setText(found);
                        verifyAsync(exePath, null);
                    } catch (Exception e) {
                        JOptionPane.showMessageDialog(frame(), "an error locating the browser has occurred");
                        ctx.alert(name(), "locate error: " + e);
                    }
                }
            }.execute();
        }

        private void choosePath(JTextField field, int mode) {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(mode);
            if (chooser.showOpenDialog(frame()) != JFileChooser.APPROVE_OPTION) {
                JOptionPane.showMessageDialog(frame(), "nothing selected!");
                return;
            }
            String path = chooser.getSelectedFile().getAbsolutePath();
            field.setText(path);
            verifyAsync(field, valid -> {
                if (valid) ctx.settings().set(field == exePath ? "pwnfox.browserpath" : "pwnfox.profilesdir", path);
            });
        }

        private void saveIfValid(JTextField field, String key) {
            String path = field.getText();
            verifyAsync(field, valid -> {
                if (valid) ctx.settings().set(key, path);
            });
        }

        private void verifyAsync(JTextField field, Consumer<Boolean> onResult) {
            ((Verifier) field.getInputVerifier()).verifyAsync(field, onResult);
        }

        private void resetNames() {
            for (ColorDef c : COLORS) {
                JButton b = buttons.get(c.cap());
                b.setText(c.cap());
                setProfileName(c.cap(), c.cap());
            }
        }

        private Frame frame() {
            return ctx == null ? null : ctx.frame();
        }
    }

    static final class Verifier extends InputVerifier {
        private final Predicate<String> validator;
        private static final Color VALID = new Color(153, 255, 153);
        private static final Color INVALID = new Color(255, 102, 102);

        Verifier(Predicate<String> validator) { this.validator = validator; }

        @Override public boolean verify(JComponent input) {
            verifyAsync((JTextField) input, null);
            return true;
        }

        void verifyAsync(JTextField input, Consumer<Boolean> onResult) {
            String text = input.getText();
            new SwingWorker<Boolean, Void>() {
                @Override protected Boolean doInBackground() { return validator.test(text); }

                @Override protected void done() {
                    if (!text.equals(input.getText())) return;
                    boolean result;
                    try {
                        result = get();
                    } catch (Exception e) {
                        result = false;
                    }
                    input.setBackground(result ? VALID : INVALID);
                    if (onResult != null) onResult.accept(result);
                }
            }.execute();
        }
    }

    static final class Browser {
        static final Set<Process> ACTIVE = ConcurrentHashMap.newKeySet();
        static final long GRACEFUL_STOP_TIMEOUT_MS = 3000;

        static final List<String> DEFAULT_ARGS = List.of(
                "--ignore-certificate-errors",
                "--disable-ipc-flooding-protection",
                "--disable-xss-auditor",
                "--disable-bundled-ppapi-flash",
                "--disable-plugins-discovery",
                "--disable-default-apps",
                "--disable-prerender-local-predictor",
                "--disable-sync",
                "--disable-breakpad",
                "--disable-crash-reporter",
                "--disable-prerender-local-predictor",
                "--disk-cache-size=0",
                "--disable-settings-window",
                "--disable-notifications",
                "--disable-speech-api",
                "--disable-file-system",
                "--disable-presentation-api",
                "--disable-permissions-api",
                "--disable-new-zip-unpacker",
                "--disable-media-session-api",
                "--no-experiments",
                "--no-events",
                "--no-first-run",
                "--no-default-browser-check",
                "--no-pings",
                "--no-service-autorun",
                "--media-cache-size=0",
                "--use-fake-device-for-media-stream",
                "--dbus-stub",
                "--disable-background-networking",
                "--disable-features=ChromeWhatsNewUI,HttpsUpgrades,ImageServiceObserveSyncDownloadStatus");

        static Process start(String exePath, String profilesPath, String colorName, String profileName,
                SuiteContext ctx) throws Exception {
            String[] extDirs = Extensions.ensure(profilesPath, colorName,
                    ctx == null ? 8080 : ctx.proxyPort());
            List<String> args = buildArgs(exePath, profilesPath, colorName, profileName, extDirs);
            ProcessBuilder builder = new ProcessBuilder(args)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = builder.start();
            ACTIVE.add(process);
            process.onExit().thenRun(() -> ACTIVE.remove(process));
            return process;
        }

        static List<String> buildArgs(String exePath, String profilesPath, String colorName,
                String profileName, String[] extDirs) {
            List<String> out = new ArrayList<>();
            out.add(exePath);
            out.addAll(DEFAULT_ARGS);
            out.add("--user-data-dir=" + Paths.get(profilesPath, "browser-data", colorName));
            out.add("--window-name=PwnChromium - " + profileName);
            out.add("--load-extension=" + String.join(",", extDirs[0], extDirs[1], extDirs[2]));
            return out;
        }

        static void stopAll() {
            Process[] processes = ACTIVE.toArray(new Process[0]);
            ACTIVE.clear();
            for (Process process : processes) process.destroy();
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(GRACEFUL_STOP_TIMEOUT_MS);
            for (Process process : processes) {
                try {
                    process.waitFor(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    deadline = System.nanoTime();
                }
                if (process.isAlive()) process.destroyForcibly();
            }
        }
    }

    static final class Extensions {

        static String[] ensure(String profilesPath, String colorName, int proxyPort) throws IOException {
            String build = "1." + System.currentTimeMillis() / 1000;
            Path base = Paths.get(profilesPath, "browser-extensions", colorName);
            Path header = base.resolve("header-extension");
            Path proxy = base.resolve("proxy-extension");
            Path theme = base.resolve("themes");
            Files.createDirectories(header);
            Files.createDirectories(proxy);
            Files.createDirectories(theme);
            String headerSw = "background-" + build + ".js";
            String proxySw = "background-" + build + ".js";
            write(header.resolve(headerSw), HEADER_JS.replace("{{colorname}}", colorName));
            write(header.resolve("manifest.json"),
                    HEADER_MANIFEST.replace("{{colorname}}", colorName)
                            .replace("{{build}}", build).replace("{{sw}}", headerSw));
            write(proxy.resolve(proxySw),
                    PROXY_JS.replace("{{proxyport}}", String.valueOf(Math.max(1, proxyPort))));
            write(proxy.resolve("manifest.json"),
                    PROXY_MANIFEST.replace("{{build}}", build).replace("{{sw}}", proxySw));
            write(proxy.resolve("popup.html"), PROXY_POPUP_HTML);
            write(proxy.resolve("popup.js"), PROXY_POPUP_JS);
            write(theme.resolve("manifest.json"),
                    THEME_MANIFEST.replace("{{colorrgb}}", colorOf(colorName) == null
                            ? "59,173,255" : colorOf(colorName).rgb()).replace("{{build}}", build));
            return new String[]{header.toString(), proxy.toString(), theme.toString()};
        }

        private static void write(Path target, String content) throws IOException {
            Files.writeString(target, content);
        }

        static final String HEADER_MANIFEST = """
                {
                    "manifest_version": 3,
                    "name": "X-PwnFox-Color Header - {{colorname}}",
                    "version": "{{build}}",
                    "permissions": [
                        "declarativeNetRequest"
                    ],
                    "host_permissions": [
                        "<all_urls>"
                    ],
                    "background": {
                        "service_worker": "{{sw}}"
                    }
                }
                """;

        static final String HEADER_JS = """
                chrome.declarativeNetRequest.updateDynamicRules({
                    removeRuleIds: [1],
                    addRules: [
                        {
                            id: 1,
                            priority: 1,
                            action: {
                                type: 'modifyHeaders',
                                requestHeaders: [
                                    {
                                        operation: 'set',
                                        header: 'x-pwnfox-color',
                                        value: '{{colorname}}'
                                    }
                                ]
                            },
                            condition: {
                                urlFilter: "*",
                                resourceTypes: [
                                    "main_frame",
                                    "sub_frame",
                                    "stylesheet",
                                    "script",
                                    "image",
                                    "font",
                                    "object",
                                    "xmlhttprequest",
                                    "ping",
                                    "csp_report",
                                    "media",
                                    "websocket",
                                    "webtransport",
                                    "webbundle",
                                    "other"
                                ]
                            },
                        }
                    ],
                });
                """;

        static final String PROXY_MANIFEST = """
                {
                    "manifest_version": 3,
                    "name": "Proxy Settings Editor",
                    "version": "{{build}}",
                    "permissions": [
                        "proxy",
                        "storage",
                        "declarativeNetRequest",
                        "webRequest",
                        "webRequestBlocking",
                        "<all_urls>"
                    ],
                    "host_permissions": [
                        "<all_urls>"
                    ],
                    "background": {
                        "service_worker": "{{sw}}"
                    },
                    "action": {
                        "default_popup": "popup.html",
                        "default_title": "Set Proxy"
                    }
                }
                """;

        static final String PROXY_JS = """
                DEFAULT_PROXY_SETTINGS = {
                    scheme: 'http',
                    host: 'localhost',
                    port: {{proxyport}},
                    bypassList: []
                }

                chrome.runtime.onInstalled.addListener(() => {
                    applyProxySettings();
                });

                chrome.runtime.onStartup.addListener(() => {
                    applyProxySettings();
                });

                chrome.runtime.onMessage.addListener((message) => {
                    if (message.action === 'applyProxySettings') {
                        applyProxySettings();
                    }
                });

                function applyProxySettings() {
                    chrome.storage.sync.get(['proxyConfig', 'proxyEnabled'], function (data) {
                        const isEnabled = data.proxyEnabled !== false;
                        const newProxyConfig = data.proxyConfig ? data.proxyConfig : DEFAULT_PROXY_SETTINGS

                        if (isEnabled) {
                            const proxyConfig = {
                                mode: 'fixed_servers',
                                rules: {
                                    singleProxy: {
                                        scheme: newProxyConfig.scheme,
                                        host: newProxyConfig.host,
                                        port: parseInt(newProxyConfig.port)
                                    },
                                    bypassList: newProxyConfig.bypass
                                }
                            };
                            chrome.proxy.settings.set(
                                { value: proxyConfig, scope: 'regular' },
                                () => {
                                    if (chrome.runtime.lastError) {
                                        console.error('Error applying proxy:', chrome.runtime.lastError);
                                    } else {
                                        console.log('Proxy settings applied:', proxyConfig);
                                    }
                                }
                            );
                        } else {
                            chrome.proxy.settings.set(
                                { value: { mode: 'direct' }, scope: 'regular' },
                                () => {
                                    if (chrome.runtime.lastError) {
                                        console.error('Error disabling proxy:', chrome.runtime.lastError);
                                    } else {
                                        console.log('Proxy disabled');
                                    }
                                }
                            );
                        }
                    });
                }

                chrome.proxy.onProxyError.addListener(function (details) {
                    console.error('Proxy error:', details);
                });

                applyProxySettings();
                """;

        static final String PROXY_POPUP_HTML = """
                <!DOCTYPE html>
                <html lang="en">

                <head>
                    <meta charset="UTF-8">
                    <meta name="viewport" content="width=device-width, initial-scale=1.0">
                    <title>Proxy Settings</title>
                    <style>
                        body {
                            font-family: Arial, sans-serif;
                            width: 250px;
                            padding: 10px;
                        }

                        label {
                            display: block;
                            margin-top: 10px;
                        }

                        input {
                            padding: 5px;
                            width: 100%;
                        }

                        button {
                            margin-top: 10px;
                            padding: 5px;
                            width: 100%;
                            background-color: #4CAF50;
                            color: white;
                            border: none;
                            cursor: pointer;
                        }

                        #toggleButton {
                            background-color: #f44336;
                        }
                    </style>
                </head>

                <body>
                    <h1>Proxy Settings</h1>
                    <form id="proxyForm">
                        <label for="scheme">Scheme (http/https):</label>
                        <input type="text" id="scheme" name="scheme" placeholder="http" required>

                        <label for="host">Proxy Host:</label>
                        <input type="text" id="host" name="host" placeholder="127.0.0.1" required>

                        <label for="port">Proxy Port:</label>
                        <input type="number" id="port" name="port" placeholder="8080" required>

                        <label for="bypass">Bypass List (comma-separated):</label>
                        <input type="text" id="bypass" name="bypass" placeholder="localhost">

                        <button type="submit">Save</button>
                    </form>

                    <button id="toggleButton">Disable Proxy</button>
                    <script src="popup.js"></script>
                </body>

                </html>
                """;

        static final String PROXY_POPUP_JS = """
                document.addEventListener('DOMContentLoaded', function () {
                    chrome.storage.sync.get(['proxyConfig', 'proxyEnabled'], function (data) {
                        if (data.proxyConfig) {
                            document.getElementById('scheme').value = data.proxyConfig.scheme;
                            document.getElementById('host').value = data.proxyConfig.host;
                            document.getElementById('port').value = data.proxyConfig.port;
                            document.getElementById('bypass').value = data.proxyConfig.bypass.join(',');
                        }
                        if (data.proxyEnabled === false) {
                            document.getElementById('toggleButton').textContent = 'Enable Proxy';
                            document.getElementById('toggleButton').style.backgroundColor = '#4CAF50';
                        } else {
                            document.getElementById('toggleButton').textContent = 'Disable Proxy';
                            document.getElementById('toggleButton').style.backgroundColor = '#f44336';
                        }
                    });

                    document.getElementById('proxyForm').addEventListener('submit', function (e) {
                        e.preventDefault();

                        const scheme = document.getElementById('scheme').value;
                        const host = document.getElementById('host').value;
                        const port = document.getElementById('port').value;
                        const bypass = document.getElementById('bypass').value.split(',');

                        const proxyConfig = {
                            scheme: scheme,
                            host: host,
                            port: port,
                            bypass: bypass
                        };
                        chrome.storage.sync.set({ proxyConfig: proxyConfig }, function () {
                            alert('Proxy settings saved!');
                        });
                    });

                    document.getElementById('toggleButton').addEventListener('click', function () {
                        chrome.storage.sync.get('proxyEnabled', function (data) {
                            const isEnabled = data.proxyEnabled !== false;
                            const newState = !isEnabled;
                            chrome.storage.sync.set({ proxyEnabled: newState }, function () {
                                if (newState) {
                                    document.getElementById('toggleButton').textContent = 'Disable Proxy';
                                    document.getElementById('toggleButton').style.backgroundColor = '#F44336';
                                } else {
                                    document.getElementById('toggleButton').textContent = 'Enable Proxy';
                                    document.getElementById('toggleButton').style.backgroundColor = '#4CAF50';
                                }
                                applyProxySettings();
                            });
                        });
                    });

                    function applyProxySettings() {
                        chrome.runtime.sendMessage({ action: 'applyProxySettings' });
                    }
                });
                """;

        static final String THEME_MANIFEST = """
                {
                    "name": "PwnFox - {{colorname}}",
                    "version": "{{build}}",
                    "description": "ThemeBeta.com",
                    "manifest_version": 3,
                    "theme": {
                        "colors": {
                            "frame": [{{colorrgb}}],
                            "toolbar": [
                                255,
                                255,
                                255
                            ],
                            "tab_text": [
                                60,
                                64,
                                67
                            ],
                            "tab_background_text": [
                                60,
                                64,
                                67
                            ],
                            "bookmark_text": [
                                60,
                                64,
                                67
                            ],
                            "ntp_background": [
                                255,
                                255,
                                255
                            ],
                            "ntp_text": [
                                0,
                                0,
                                0
                            ],
                            "ntp_link": [
                                6,
                                55,
                                116
                            ],
                            "button_background": [
                                0,
                                0,
                                0,
                                0
                            ]
                        },
                        "tints": {
                            "buttons": [
                                0,
                                0,
                                0.44
                            ]
                        },
                        "properties": {
                            "ntp_background_alignment": "bottom",
                            "ntp_background_repeat": "no-repeat"
                        }
                    }
                }
                """;
    }
}
