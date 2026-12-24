package dev.opencollab.paletter.internal.behaviour;

import org.junit.jupiter.api.Test;
import org.openjdk.jol.info.GraphLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A column keeps a byte per position while it has at most 255 distinct values, and a reference per position past that. */
class ColumnTest {
    @Test
    void fewDistinctValuesTakeAByteEach() {
        Object[] values = new Object[10_000];
        for (int i = 0; i < values.length; i++) {
            // new boxes: the column keeps one of each value
            values[i] = i % 3 == 0 ? null : Float.valueOf(i % 17 / 4f);
        }
        Column column = Column.of(values);
        for (int i = 0; i < values.length; i++) {
            assertEquals(values[i], column.get(i), "position " + i);
        }
        assertSame(column.get(1), column.get(1 + 17 * 3));
        long size = GraphLayout.parseInstance(column).totalSize();
        assertTrue(size < values.length + 1_024, size + " bytes");
    }

    @Test
    void manyDistinctValuesKeepAReferenceEach() {
        Object[] values = new Object[300];
        for (int i = 0; i < values.length; i++) {
            values[i] = "value " + i;
        }
        Column column = Column.of(values);
        for (int i = 0; i < values.length; i++) {
            assertSame(values[i], column.get(i));
        }
        // The values and an array like theirs: sizes, not addresses, so a collection between the walks does not count
        long size = GraphLayout.parseInstance(column).totalSize();
        long own = GraphLayout.parseInstance((Object) values).totalSize();
        assertTrue(size <= own + 64, size + " bytes, the values and their array " + own);
    }

    @Test
    void zeroAndNegativeZeroStayApart() {
        Column column = Column.of(new Object[] {0.0f, -0.0f, null});
        assertEquals(0.0f, column.get(0));
        assertEquals(-0.0f, column.get(1));
        assertNotSame(column.get(0), column.get(1));
        assertNull(column.get(2));
    }

    @Test
    void emptyAndUnknownColumns() {
        Column.of(new Object[0]);
        Column unknown = Column.of(new Object[3]);
        assertNull(unknown.get(0));
        assertNull(unknown.get(2));
    }
}
