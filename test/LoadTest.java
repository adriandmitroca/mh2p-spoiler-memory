/** Loads and links the patched manager as the HMI would: the mod jar first on the classpath, then lsd.jar. */
public class LoadTest {
    public static void main(String[] a) throws Exception {
        Class c = Class.forName(a[0], true, LoadTest.class.getClassLoader());
        Class m = Class.forName("mod.spoilermemory.SpoilerMemory", true, LoadTest.class.getClassLoader());
        System.out.println("loaded " + c.getName() + " from " + c.getProtectionDomain().getCodeSource().getLocation()
                + ", " + m.getName() + " from " + m.getProtectionDomain().getCodeSource().getLocation());
    }
}
