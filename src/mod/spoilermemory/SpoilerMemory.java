package mod.spoilermemory;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

import de.audi.app.car.api.sys.resources.drivingcharacteristics.spoiler.IDrivingCharacteristicsSpoilerResource;
import de.audi.atip.utils.generics.Consumer;

/**
 * Rear spoiler memory for MH2p. If the driver left the spoiler extended, it is extended again
 * after the next start, with one short pulse on the same DSI call the MMI spoiler button uses.
 *
 * Java 1.4 source on purpose: the class is rewritten to class version 48 for the MH2p J9 VM,
 * so no generics, autoboxing, StringBuilder or "+" string concatenation (javac emits StringBuilder).
 */
public final class SpoilerMemory {

    /** Overridable only for the desktop test harness. */
    static String dir = System.getProperty("spoilermemory.dir", "/mnt/ota/modkit");

    // A state change counts as the driver's choice only this soon after a button press.
    // J223 also moves the spoiler by itself (at switch-off, and by speed in automatic mode);
    // those changes must not overwrite the remembered choice.
    static final long USER_WINDOW_MS = 10000;
    static final long SETTLE_MS = 3000;
    static final long PULSE_MS = 150;
    static final long VERIFY_MS = 5000;
    static final long HOLD_WAIT_MS = 10000;
    static final long POLL_MS = 200;
    static final long SECOND_SETTLE_MS = 1000;
    static final long LOG_LIMIT = 262144;

    private static boolean attached = false;
    private static boolean bootHandled = false;
    private static boolean pulseActive = false;
    private static boolean holdSeen = false;
    private static boolean remembered = false;
    private static long lastUserPressMs = 0;
    private static String lastState = "INVALID";
    private static String lastMessage = "INVALID";
    static Consumer ctrl;

    // Strong references to the listeners and subscriptions, so nothing can collect them.
    private static final Object[] KEEP = new Object[8];

    private SpoilerMemory() {
    }

    /** Called once from the end of DrivingCharacteristicsSpoilerAccessManager's constructor. Never throws. */
    public static void attach(Object manager) {
        try {
            if (!claimAttach()) {
                return;
            }
            remembered = readMemory();
            log(concat("BOOT spoilermemory v1, remembered=", remembered ? "EXTENDED" : "RETRACTED"));
            IDrivingCharacteristicsSpoilerResource r = (IDrivingCharacteristicsSpoilerResource) manager;
            ctrl = r.actuationCtrl();
            KEEP[0] = new Listener(Listener.STATE);
            KEEP[1] = r.state().subscribe((Consumer) KEEP[0]);
            KEEP[2] = new Listener(Listener.ACTUATION);
            KEEP[3] = r.actuation().subscribe((Consumer) KEEP[2]);
            KEEP[4] = new Listener(Listener.MESSAGE);
            KEEP[5] = r.message().subscribe((Consumer) KEEP[4]);
            log("attached");
        } catch (Throwable t) {
            log(concat("ERROR attach ", String.valueOf(t)));
        }
    }

    // Every lock is the class monitor, taken only through static synchronized methods:
    // synchronized (SpoilerMemory.class) compiles to ldc of a class constant, which class version 48 forbids.
    private static synchronized boolean claimAttach() {
        if (attached) {
            return false;
        }
        attached = true;
        return true;
    }

    static synchronized void onState(String s, long now) {
        lastState = s;
        boolean end = "EXTENDED".equals(s) || "RETRACTED".equals(s);
        if (!end) {
            return;
        }
        boolean userChoice = lastUserPressMs > 0 && now - lastUserPressMs <= USER_WINDOW_MS;
        if (!bootHandled) {
            bootHandled = true;
            // The first end position after a start is J223's own, unless the driver pressed before
            // the state was known (the car reported it up to 276 s after boot).
            if (!userChoice) {
                if (remembered && "RETRACTED".equals(s)) {
                    Thread t = new Thread(new Pulse(), "SpoilerMemoryPulse");
                    t.setDaemon(true);
                    t.start();
                } else {
                    log(concat("boot: nothing to do, state=", s));
                }
                return;
            }
        }
        if (userChoice) {
            boolean extended = "EXTENDED".equals(s);
            if (extended != remembered) {
                remembered = extended;
                writeMemory(extended);
                log(concat("remember ", s));
            }
        }
    }

    static synchronized void onActuation(String v, long now) {
        if ("true".equals(v) && !pulseActive) {
            lastUserPressMs = now;
        }
    }

    static synchronized void onMessage(String v) {
        lastMessage = v;
        if (pulseActive && "RETRACTING_HOLD_BUTTON".equals(v)) {
            holdSeen = true;
        }
    }

    static synchronized boolean holdCleared() {
        return holdSeen && "NO_MESSAGE".equals(lastMessage);
    }

    static synchronized boolean stillRetracted() {
        return "RETRACTED".equals(lastState);
    }

    static synchronized boolean mayPulse() {
        return "RETRACTED".equals(lastState) && "NO_MESSAGE".equals(lastMessage);
    }

    static synchronized void setPulseActive(boolean active) {
        pulseActive = active;
    }

    static synchronized String describe() {
        return concat(concat("state=", lastState), concat(" message=", lastMessage));
    }

    /** Restores the remembered position once. Sends false in every case where it sent true. */
    private static final class Pulse implements Runnable {
        private boolean sentTrue = false;

        private void press() throws InterruptedException {
            sentTrue = true;
            ctrl.accept(Boolean.TRUE);
            Thread.sleep(PULSE_MS);
            ctrl.accept(Boolean.FALSE);
            sentTrue = false;
        }

        private boolean waitHoldCleared() throws InterruptedException {
            for (long waited = 0; waited < HOLD_WAIT_MS; waited += POLL_MS) {
                Thread.sleep(POLL_MS);
                if (holdCleared()) {
                    return true;
                }
                if (!stillRetracted()) {
                    return false;
                }
            }
            return false;
        }

        public void run() {
            try {
                Thread.sleep(SETTLE_MS);
                if (!mayPulse()) {
                    log(concat("restore skipped: ", describe()));
                    return;
                }
                setPulseActive(true);
                log("restore: pulse");
                press();
                if (waitHoldCleared()) {
                    Thread.sleep(SECOND_SETTLE_MS);
                    if (mayPulse()) {
                        log("restore: second pulse");
                        press();
                    } else {
                        log(concat("second pulse skipped: ", describe()));
                    }
                }
                Thread.sleep(VERIFY_MS);
                log(concat("restore result: ", describe()));
            } catch (Throwable t) {
                log(concat("ERROR restore ", String.valueOf(t)));
            } finally {
                if (sentTrue) {
                    try {
                        ctrl.accept(Boolean.FALSE);
                    } catch (Throwable ignored) {
                    }
                }
                setPulseActive(false);
            }
        }
    }

    private static final class Listener implements Consumer {
        static final int STATE = 0;
        static final int ACTUATION = 1;
        static final int MESSAGE = 2;
        private static final String[] NAMES = {"state", "actuation", "message"};
        private final int kind;

        Listener(int kind) {
            this.kind = kind;
        }

        public void accept(Object value) {
            try {
                String v = String.valueOf(value);
                long now = System.currentTimeMillis();
                log(concat(concat(NAMES[kind], "="), v));
                if (kind == STATE) {
                    onState(v, now);
                } else if (kind == ACTUATION) {
                    onActuation(v, now);
                } else {
                    onMessage(v);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    static boolean readMemory() {
        FileInputStream in = null;
        try {
            in = new FileInputStream(new File(dir, "spoiler_memory.txt"));
            return in.read() == '1';
        } catch (Throwable t) {
            return false;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    static void writeMemory(boolean extended) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(new File(dir, "spoiler_memory.txt"), false);
            out.write(extended ? '1' : '0');
        } catch (Throwable t) {
            log(concat("ERROR write memory ", String.valueOf(t)));
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Never throws: it runs inside the stock manager constructor and DSI callbacks. */
    static synchronized void log(String event) {
        FileOutputStream out = null;
        try {
            File f = new File(new File(dir, "Logs"), "spoiler_memory.log");
            if (f.length() > LOG_LIMIT) {
                return;
            }
            StringBuffer line = new StringBuffer(96);
            line.append(System.currentTimeMillis()).append(' ').append(event).append('\n');
            out = new FileOutputStream(f, true);
            out.write(line.toString().getBytes());
        } catch (Throwable ignored) {
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    static String concat(String a, String b) {
        return new StringBuffer(a.length() + b.length()).append(a).append(b).toString();
    }
}
