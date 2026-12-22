package org.frknkrc44.hma_oss.zygote.util;

import android.database.Cursor;
import android.database.MatrixCursor;

/** Copies only existing rows, preserving projection order, duplicate columns and cell types. */
public final class SettingsCursor {
    private SettingsCursor() {}

    public interface Lookup { Replacement find(String name); }
    public static final class Replacement {
        public final String value;
        public Replacement(String value) { this.value = value; }
    }

    public static MatrixCursor copy(Cursor source, int visibleColumns, String uriName, Lookup lookup) {
        String[] columns = source.getColumnNames();
        if (visibleColumns < 0 || visibleColumns > columns.length) {
            throw new IllegalArgumentException("Invalid visible column count");
        }
        MatrixCursor output = new MatrixCursor(java.util.Arrays.copyOf(columns, visibleColumns), source.getCount());
        int originalPosition = source.getPosition();
        int nameColumn = source.getColumnIndex("name");
        try {
            source.moveToPosition(-1);
            while (source.moveToNext()) {
                String name = uriName != null ? uriName : nameColumn < 0 ? null : source.getString(nameColumn);
                Replacement replacement = name == null ? null : lookup.find(name);
                Object[] row = new Object[visibleColumns];
                for (int i = 0; i < visibleColumns; i++) {
                    if ("value".equals(columns[i]) && replacement != null) {
                        row[i] = replacement.value;
                    } else {
                        switch (source.getType(i)) {
                            case Cursor.FIELD_TYPE_NULL: row[i] = null; break;
                            case Cursor.FIELD_TYPE_INTEGER: row[i] = source.getLong(i); break;
                            case Cursor.FIELD_TYPE_FLOAT: row[i] = source.getDouble(i); break;
                            case Cursor.FIELD_TYPE_BLOB: row[i] = source.getBlob(i); break;
                            default: row[i] = source.getString(i);
                        }
                    }
                }
                output.addRow(row);
            }
            output.setExtras(source.getExtras());
            return output;
        } catch (Throwable error) {
            output.close();
            throw error;
        } finally {
            source.moveToPosition(originalPosition);
        }
    }
}
