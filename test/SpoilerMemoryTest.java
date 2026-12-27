package mod.spoilermemory;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import de.audi.atip.utils.generics.Consumer;

/**
 * Desktop test of the state machine, fed with the event order seen in spoiler_log.txt from the car.
 * One scenario per JVM, because the class keeps its state in statics (one boot = one JVM, as on the unit).
 * Usage: java -Dspoilermemory.dir=<tmp> mod.spoilermemory.SpoilerMemoryTest <scenario> <memory: none|0|1>
 */
public class SpoilerMemoryTest {
    static final List<Object> sent = new ArrayList<>();
    static boolean throwOnTrue = false;

    public static void main(String[] a) throws Exception {
        String scenario = a[0];
        File dir = new File(SpoilerMemory.dir);
        new File(dir, "Logs").mkdirs();
        File mem = new File(dir, "spoiler_memory.txt");
        mem.delete();
        if (!a[1].equals("none")) {
            try (FileOutputStream o = new FileOutputStream(mem)) { o.write(a[1].charAt(0)); }
        }
        if (scenario.equals("ctrl-throws")) throwOnTrue = true;
        Consumer recorder = new Consumer() {
            public void accept(Object v) {
                sent.add(v);
                if (throwOnTrue && Boolean.TRUE.equals(v)) throw new RuntimeException("dsi down");
            }
        };
        if (scenario.equals("attach")) {
            attach(recorder, mem);
            return;
        }
        SpoilerMemory.ctrl = scenario.equals("null-ctrl") ? null : recorder;
        // attach() is not called: it needs the real Audi resource. Read the memory the same way it does.
        Field f = SpoilerMemory.class.getDeclaredField("remembered");
        f.setAccessible(true);
        f.setBoolean(null, SpoilerMemory.readMemory());

        long t = 1000;
        boot(t);
        switch (scenario) {
            case "remember-extend":        // log: boot RETRACTED, press, EXTENDED 2.4 s later
                SpoilerMemory.onState("RETRACTED", t += 5000);
                press(t += 100000); SpoilerMemory.onState("EXTENDED", t += 2400); break;
            case "early-press":            // memory 0, driver extends before J223 reported any state: no pulse, memory 1
                press(t += 2000); SpoilerMemory.onState("EXTENDED", t += 2400); Thread.sleep(3500); break;
            case "early-press-stale":      // memory 1, press before any state; J223 first reports the old RETRACTED, then EXTENDED
                press(t += 2000); SpoilerMemory.onState("RETRACTED", t += 300); SpoilerMemory.onState("EXTENDED", t += 2400);
                Thread.sleep(3500); break;
            case "null-ctrl":              // memory 1, actuationCtrl() gave null: the pulse must fail quietly
                SpoilerMemory.onState("RETRACTED", t += 5000); SpoilerMemory.onMessage("NO_MESSAGE"); Thread.sleep(3500); break;
            case "restore":                // memory 1, boot RETRACTED, quiet bus
                SpoilerMemory.onState("RETRACTED", t += 5000); SpoilerMemory.onMessage("NO_MESSAGE");
                Thread.sleep(3400);        // pulse fires at 3 s and lasts 150 ms
                SpoilerMemory.onActuation("true", t += 3200); SpoilerMemory.onActuation("false", t += 150); // echo of our own pulse
                SpoilerMemory.onState("EXTENDED", t += 2400); Thread.sleep(5500); break;
            case "restore-hold":
                SpoilerMemory.onState("RETRACTED", t += 5000); SpoilerMemory.onMessage("NO_MESSAGE");
                Thread.sleep(3400);
                SpoilerMemory.onMessage("RETRACTING_HOLD_BUTTON"); Thread.sleep(1000);
                SpoilerMemory.onMessage("NO_MESSAGE"); Thread.sleep(2500); break;
            case "hold-blocked":
                SpoilerMemory.onState("RETRACTED", t += 5000); SpoilerMemory.onMessage("NO_MESSAGE");
                Thread.sleep(3400);
                SpoilerMemory.onMessage("RETRACTING_HOLD_BUTTON"); Thread.sleep(500);
                SpoilerMemory.onMessage("NO_MESSAGE"); Thread.sleep(300);
                SpoilerMemory.onMessage("THERMAL_PROTECTION"); Thread.sleep(1500); break;
            case "blocked":                // memory 1, J223 reports thermal protection
                SpoilerMemory.onState("RETRACTED", t += 5000); SpoilerMemory.onMessage("THERMAL_PROTECTION"); Thread.sleep(3500); break;
            case "boot-extended":          // memory 1, spoiler still up at start, then driver retracts
                SpoilerMemory.onState("EXTENDED", t += 5000); SpoilerMemory.onMessage("NO_MESSAGE");
                Thread.sleep(3500); press(t += 60000); SpoilerMemory.onState("RETRACTED", t += 2400); break;
            case "auto-move":              // memory 1, J223 moves by itself, no press: memory must stay
                SpoilerMemory.onState("EXTENDED", t += 5000); Thread.sleep(3500);
                SpoilerMemory.onState("RETRACTED", t += 600000); SpoilerMemory.onState("EXTENDED", t += 60000); break;
            case "ctrl-throws":            // memory 1, the DSI call fails on true: false must still be sent
                SpoilerMemory.onState("RETRACTED", t += 5000); SpoilerMemory.onMessage("NO_MESSAGE"); Thread.sleep(3500); break;
            default: throw new IllegalArgumentException(scenario);
        }
        System.out.println(scenario + " sent=" + sent + " memory=" + (mem.exists() ? (char) new java.io.FileInputStream(mem).read() : '-'));
    }

    /** Runs the real attach() against a proxy of the Audi resource whose properties emit INVALID on subscribe, as the car does. */
    static void attach(Consumer recorder, File mem) throws Exception {
        final List<Object> subscribed = new ArrayList<>();
        ClassLoader cl = SpoilerMemoryTest.class.getClassLoader();
        final Object subscription = Proxy.newProxyInstance(cl,
                new Class<?>[] {Class.forName("de.audi.atip.utils.reactive.observables.Subscription")}, (p, m, args) -> null);
        final Object property = Proxy.newProxyInstance(cl,
                new Class<?>[] {Class.forName("de.audi.atip.utils.reactive.properties.ReadOnlyProperty")}, (p, m, args) -> {
                    if (!m.getName().equals("subscribe")) throw new IllegalStateException("unexpected " + m);
                    subscribed.add(args[0]);
                    ((Consumer) args[0]).accept("INVALID");
                    return subscription;
                });
        Object resource = Proxy.newProxyInstance(cl, new Class<?>[] {Class.forName(
                "de.audi.app.car.api.sys.resources.drivingcharacteristics.spoiler.IDrivingCharacteristicsSpoilerResource")},
                (p, m, args) -> m.getName().equals("actuationCtrl") ? recorder : property);
        SpoilerMemory.attach(resource);
        SpoilerMemory.attach(resource);
        if (SpoilerMemory.ctrl != recorder) throw new AssertionError("ctrl not taken from actuationCtrl()");
        if (subscribed.size() != 3) throw new AssertionError("subscriptions: " + subscribed.size());
        Field keep = SpoilerMemory.class.getDeclaredField("KEEP");
        keep.setAccessible(true);
        Object[] k = (Object[]) keep.get(null);
        for (int i = 0; i < 6; i++) if (k[i] == null) throw new AssertionError("KEEP[" + i + "] empty");
        Field remembered = SpoilerMemory.class.getDeclaredField("remembered");
        remembered.setAccessible(true);
        System.out.println("attach subscriptions=3 remembered=" + remembered.getBoolean(null)
                + " memory=" + (mem.exists() ? (char) new java.io.FileInputStream(mem).read() : '-'));
    }

    static void boot(long t) {
        SpoilerMemory.onState("INVALID", t); SpoilerMemory.onActuation("false", t); SpoilerMemory.onMessage("INVALID");
    }

    static void press(long t) {
        SpoilerMemory.onActuation("true", t); SpoilerMemory.onActuation("false", t + 150);
    }
}
