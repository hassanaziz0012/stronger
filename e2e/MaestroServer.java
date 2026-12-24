import java.io.*;
import java.lang.reflect.*;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import maestro.*;
import maestro.android.AndroidDeviceConnection;
import maestro.drivers.AndroidDriver;
import maestro.orchestra.*;
import maestro.orchestra.util.Env;
import maestro.orchestra.yaml.YamlCommandReader;

/**
 * One Maestro for a whole run of the phone tests. `maestro test` starts a JVM and installs its helper apps
 * on the phone for every flow, and `maestro hierarchy` for every look at the screen: 5 to 15 s each time,
 * up to 30 times a test. This keeps one going and runs the same flow files with Maestro's own code
 * (its jars, unchanged), so a flow passes or fails exactly as under `maestro test`.
 *
 * Three things differ:
 * - Before a tap Maestro waits for the screen to be still by asking Android for window updates for at least
 *   0.75 s, even when nothing moves. It has a second way, which it always uses after a tap: read the screen
 *   until two readings are the same. This uses that one for both, and after a tap first gives the screen
 *   half a second to start changing, so "still" can't mean "not started yet".
 * - Maestro types by pressing one key at a time and waiting in between, up to 0.4 s a letter. This has
 *   Android press the same keys in one go (`input text`, `input keyevent`), once the field that was
 *   tapped has the focus (without that wait, a number now and then lands in the field before it), and goes on
 *   once the text is there.
 * - Maestro takes a screenshot before and after each tap, to try again if nothing changed. That is only for
 *   flows with `retryTapIfNoChange`, which no flow here uses, so this leaves them out.
 *
 * It uses parts of Maestro that aren't a public API: when changing MAESTRO_VERSION in e2e.yml, run the
 * phone tests; anything that no longer fits fails at the start of the run.
 *
 *   java -cp "$MAESTRO_HOME/lib/*" MaestroServer.java <emulator serial> <socket>
 *
 * lib.sh talks to it through maestro.py. A request is one argument per line: `flow <file> <output folder>
 * KEY=VALUE...` or `hierarchy`. The answer is `ok` or `failed` on the first line, then text.
 */
public class MaestroServer {
    public static void main(String[] args) throws Exception {
        try {
            serve(args[0], Path.of(args[1]));
        } catch (Throwable e) {
            e.printStackTrace();
        }
        System.exit(1); // Maestro's threads would keep it alive
    }

    static void serve(String serial, Path socket) throws Exception {
        Driver android = connect(serial);
        Maestro maestro = Maestro.Companion.android(faster(android, serial), true);
        Files.deleteIfExists(socket);
        try (ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            server.bind(UnixDomainSocketAddress.of(socket));
            while (true) { // one at a time: there is one phone
                try (SocketChannel client = server.accept()) {
                    String[] request = new String(Channels.newInputStream(client).readAllBytes(), StandardCharsets.UTF_8).split("\n");
                    String answer;
                    try {
                        answer = "ok\n" + switch (request[0]) {
                            case "hierarchy" -> hierarchy(android);
                            case "flow" -> flow(maestro, request);
                            default -> throw new IllegalArgumentException("unknown request " + request[0]);
                        };
                    } catch (Throwable e) {
                        answer = "failed\n" + e.getClass().getSimpleName() + ": " + e.getMessage();
                    }
                    client.write(java.nio.ByteBuffer.wrap(answer.getBytes(StandardCharsets.UTF_8)));
                } catch (IOException e) {
                    System.err.println("the caller went away: " + e);
                }
            }
        }
    }

    // Kotlin's default arguments: a bit in the last number for each one left out.
    static Driver connect(String serial) throws Exception {
        Object connection = null;
        for (Method m : AndroidDeviceConnection.Companion.class.getMethods()) {
            if (m.getName().equals("byId$default")) {
                connection = m.invoke(null, AndroidDeviceConnection.Companion, serial, null, 0, 0b110, null);
            }
        }
        if (connection == null) throw new IllegalStateException("Maestro can't find " + serial);
        for (Constructor<?> c : AndroidDriver.class.getConstructors()) {
            if (c.isSynthetic()) return (Driver) c.newInstance(connection, serial, true, null, null, 0L, 0b111000, null);
        }
        throw new IllegalStateException("AndroidDriver has changed");
    }

    static Driver faster(Driver android, String serial) {
        return (Driver) Proxy.newProxyInstance(Driver.class.getClassLoader(), new Class<?>[] {Driver.class}, new InvocationHandler() {
            TreeNode screen; // as last read
            Point tapped; // since the last typing
            String hadFocus; // before that tap
            boolean justTapped;
            boolean aimed, landed; // where in a tap Maestro is: about to tap, or done with it

            @Override
            public Object invoke(Object proxy, Method method, Object[] a) throws Throwable {
                long t0 = System.nanoTime();
                try { return invoke2(proxy, method, a); } finally {
                    System.err.printf("TIME %s %d%n", method.getName(), (System.nanoTime() - t0) / 1000000);
                }
            }
            Object invoke2(Object proxy, Method method, Object[] a) throws Throwable {
                String name = method.getName();
                if (name.equals("tap")) {
                    tapped = (Point) a[0];
                    hadFocus = label(focused(screen));
                    justTapped = true;
                    aimed = false;
                }
                if (name.startsWith("waitForAppToSettle")) {
                    aimed = a[1] != null; // only the wait before a tap names the app
                    landed = justTapped;
                    if (justTapped) { trace(); long t = System.nanoTime(); waitForChange(); System.err.printf("TIME change %d%n", (System.nanoTime() - t) / 1000000); }
                    justTapped = false;
                    a[1] = null; // (screen, app id, timeout): without an app id it compares screens
                }
                // (sink, compressed): the ones a flow asks for aren't compressed.
                if (name.equals("takeScreenshot") && (aimed || landed) && (boolean) a[1]) {
                    aimed = landed = false;
                    throw new IOException("left out"); // Maestro goes on without
                }
                // Anything but plain text goes Maestro's way (its own keyboard). `input` takes %s for a space.
                if (name.equals("inputText") && ((String) a[0]).matches("[ -$&-~]+")) {
                    waitForFocus();
                    adb(serial, "input text '" + ((String) a[0]).replace("'", "'\\''") + "'");
                    waitForText((String) a[0]);
                    return null;
                }
                if (name.equals("eraseText")) {
                    waitForFocus();
                    adb(serial, "input keyevent" + " KEYCODE_DEL".repeat((int) a[0]));
                    return null;
                }
                try {
                    Object result = method.invoke(android, a);
                    if (result instanceof TreeNode read) screen = read;
                    return result;
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            }

            static void flat(TreeNode n, List<String> out) { out.add(n.getAttributes().toString()); for (TreeNode c : n.getChildren()) flat(c, out); }
            void trace() throws Exception {
                long t0 = System.nanoTime(); List<String> prev = new ArrayList<>(); if (screen != null) flat(screen, prev); int same = 0;
                for (int i = 0; i < 40 && same < 3; i++) {
                    long r0 = System.nanoTime(); List<String> now = new ArrayList<>(); flat(android.contentDescriptor(false), now); long r1 = System.nanoTime();
                    List<String> d = new ArrayList<>(now); d.removeAll(prev); List<String> g = new ArrayList<>(prev); g.removeAll(now);
                    same = d.isEmpty() && g.isEmpty() ? same + 1 : 0;
                    System.err.printf("SETTLE read %d at %d (%dms) +%d -%d %s | %s%n", i, (r1 - t0) / 1000000, (r1 - r0) / 1000000, d.size(), g.size(), d.isEmpty() ? "" : brief(d.get(0)), g.isEmpty() ? "" : brief(g.get(0)));
                    prev = now;
                }
            }
            static String brief(String a) { StringBuilder b = new StringBuilder(); for (String k : new String[] {"text", "accessibilityText", "bounds", "resource-id", "focused", "checked"}) { Matcher m = Pattern.compile("\\b" + k + "=([^=]*)(, |}$)").matcher(a); if (m.find()) b.append(m.group(1)).append(' '); } return b.toString(); }
            void waitForChange() throws InterruptedException {
                for (long end = System.currentTimeMillis() + 500; System.currentTimeMillis() < end; Thread.sleep(30)) {
                    if (!android.contentDescriptor(false).equals(screen)) return;
                }
            }

            // The keyboard hands the last letters to the app a moment after the keys were pressed.
            void waitForText(String typed) throws InterruptedException {
                for (long end = System.currentTimeMillis() + 1500; ; Thread.sleep(30)) {
                    TreeNode field = focused(android.contentDescriptor(false));
                    String text = field == null ? "" : field.getAttributes().getOrDefault("text", "");
                    if (text.contains(typed)) return;
                    if (System.currentTimeMillis() > end) {
                        // A hidden token shows as dots, and some fields tidy up what's typed.
                        System.err.println("typed " + typed.length() + " letters, but the field shows " + text.length());
                        return;
                    }
                }
            }

            // The field that was tapped has the focus when it's where the tap was, or when it isn't the one that
            // had it before: the keyboard coming up can move the page.
            void waitForFocus() throws InterruptedException {
                if (tapped == null) return;
                for (long end = System.currentTimeMillis() + 2000; ; Thread.sleep(30)) {
                    TreeNode field = focused(android.contentDescriptor(false));
                    if (field != null && (covers(field, tapped) || !label(field).equals(hadFocus))) break;
                    if (System.currentTimeMillis() > end) {
                        System.err.println("typing, though " + label(field) + " has the focus and not what's at " + tapped);
                        break;
                    }
                }
                tapped = null;
            }
        });
    }

    static TreeNode focused(TreeNode node) {
        // The keyboard's own keys can have a focus too.
        if (node == null || node.getAttributes().getOrDefault("resource-id", "").contains(".inputmethod.")) return null;
        for (TreeNode child : node.getChildren()) {
            TreeNode found = focused(child);
            if (found != null) return found;
        }
        return Boolean.TRUE.equals(node.getFocused()) ? node : null;
    }

    // Not its text, which can still be changing.
    static String label(TreeNode node) {
        if (node == null) return "nothing";
        Map<String, String> a = node.getAttributes();
        return a.get("accessibilityText") + "/" + a.get("hintText") + "/" + a.get("resource-id");
    }

    static final Pattern BOUNDS = Pattern.compile("\\[(-?\\d+),(-?\\d+)]\\[(-?\\d+),(-?\\d+)]");

    static boolean covers(TreeNode node, Point at) {
        Matcher m = BOUNDS.matcher(node.getAttributes().getOrDefault("bounds", ""));
        return m.matches() && Integer.parseInt(m.group(1)) <= at.getX() && at.getX() <= Integer.parseInt(m.group(3))
            && Integer.parseInt(m.group(2)) <= at.getY() && at.getY() <= Integer.parseInt(m.group(4));
    }

    static void adb(String serial, String command) throws Exception {
        Process p = new ProcessBuilder("adb", "-s", serial, "shell", command).redirectErrorStream(true).start();
        String said = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (p.waitFor() != 0 || said.contains("Error")) throw new IllegalStateException("adb shell " + command + ": " + said);
    }

    static String flow(Maestro maestro, String[] request) throws Throwable {
        Path file = Path.of(request[1]).toAbsolutePath();
        Path output = Files.createDirectories(Path.of(request[2]));
        Map<String, String> env = new HashMap<>();
        for (int i = 3; i < request.length; i++) {
            int eq = request[i].indexOf('=');
            env.put(request[i].substring(0, eq), request[i].substring(eq + 1));
        }
        List<MaestroCommand> commands = Env.INSTANCE.withEnv(read(file), env);
        Orchestra orchestra = orchestra(maestro, output);
        // Any step that fails throws from here.
        Orchestra.FlowResult result = (Orchestra.FlowResult) BuildersKt.runBlocking(
            EmptyCoroutineContext.INSTANCE, (scope, then) -> orchestra.runFlow(commands, then));
        if (!result.getSuccess()) throw new IllegalStateException("the flow failed: " + result.getDebugOutput().getException());
        return "";
    }

    @SuppressWarnings("unchecked")
    static List<MaestroCommand> read(Path file) throws Throwable {
        for (Method m : YamlCommandReader.class.getMethods()) {
            if (m.getName().equals("readCommands$default")) {
                try {
                    return (List<MaestroCommand>) m.invoke(null, YamlCommandReader.INSTANCE, file, null, 0b10, null);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            }
        }
        throw new IllegalStateException("YamlCommandReader has changed");
    }

    // Everything but the phone and the output folder as `maestro test` has it.
    static Orchestra orchestra(Maestro maestro, Path output) throws Exception {
        for (Constructor<?> c : Orchestra.class.getConstructors()) {
            if (!c.isSynthetic()) continue;
            Class<?>[] types = c.getParameterTypes();
            Object[] a = new Object[types.length];
            for (int i = 0; i < a.length; i++) a[i] = types[i] == long.class ? (Object) 0L : types[i] == boolean.class ? (Object) false : null;
            a[0] = maestro;
            a[1] = output;
            a[a.length - 2] = ~0b11;
            return (Orchestra) c.newInstance(a);
        }
        throw new IllegalStateException("Orchestra has changed");
    }

    // One line per node that has text, a description or an id: see hierarchy_text in lib.sh.
    static String hierarchy(Driver android) {
        StringBuilder out = new StringBuilder();
        walk(android.contentDescriptor(false), 0, out);
        return out.toString();
    }

    static void walk(TreeNode node, int depth, StringBuilder out) {
        Map<String, String> a = node.getAttributes();
        String text = a.getOrDefault("text", ""), desc = a.getOrDefault("accessibilityText", ""), id = a.getOrDefault("resource-id", "");
        if (!text.isEmpty() || !desc.isEmpty() || !id.isEmpty()) {
            out.append("  ".repeat(depth)).append('[').append(a.getOrDefault("bounds", "?")).append("] text=").append(quote(text))
                .append(" desc=").append(quote(desc)).append(" id=").append(quote(id))
                .append(" enabled=").append(Boolean.TRUE.equals(node.getEnabled())).append(" checked=").append(Boolean.TRUE.equals(node.getChecked()))
                .append(" selected=").append(Boolean.TRUE.equals(node.getSelected())).append('\n');
        }
        for (TreeNode child : node.getChildren()) walk(child, depth + 1, out);
    }

    static String quote(String s) {
        return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + '"';
    }
}
