import org.openleaf.reader.core.ExplorePaging;

public class ExplorePagingTest {
    public static void main(String[] args) {
        expect("yes", ExplorePaging.next(1, true, true));
        expect("no", ExplorePaging.next(2, true, false));
        expect("unknown", ExplorePaging.next(1, true, null));
        expect("no", ExplorePaging.next(1, false, true));
        expect("no", ExplorePaging.next(1, false, null));
        expect("no", ExplorePaging.next(2, false, true));
        expect("yes", ExplorePaging.next(999, true, true));
        expect("no", ExplorePaging.next(1000, true, true));
        expect("no", ExplorePaging.next(1000, true, null));
        for (int invalid : new int[] {0, 1001}) {
            try {
                ExplorePaging.next(invalid, true, null);
                throw new AssertionError("accepted invalid page " + invalid);
            } catch (IllegalArgumentException expected) { }
        }
        System.out.println("PASS ExplorePagingTest (11 checks)");
    }

    private static void expect(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
