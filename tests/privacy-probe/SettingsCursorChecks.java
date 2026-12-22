package dev.iqoosu.probe;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.Bundle;
import org.json.JSONObject;
import org.frknkrc44.hma_oss.zygote.util.SettingsCursor;

/** Runs the production cursor transformation against Android's real cursor implementation. */
public final class SettingsCursorChecks {
    public static JSONObject run() throws Exception {
        JSONObject checks = new JSONObject();
        String[][] projections = {{"name", "value"}, {"value", "name"},
            {"value", "value", "name"}, {"value", "name"}, {"name"}, {}};
        for (int p = 0; p < projections.length; p++) {
            MatrixCursor source = new MatrixCursor(projections[p]);
            for (String key : new String[]{"adb_enabled", "unrelated", "hidden_api_policy"}) {
                Object[] row = new Object[projections[p].length];
                for (int i=0; i<row.length; i++) row[i] = "name".equals(projections[p][i]) ? key : "1";
                source.addRow(row);
            }
            int visible = p == 3 ? 1 : projections[p].length;
            Bundle extras = new Bundle(); extras.putString("test", "preserved"); source.setExtras(extras);
            source.moveToPosition(1);
            try (MatrixCursor out = SettingsCursor.copy(source, visible, null, name ->
                    "adb_enabled".equals(name) ? new SettingsCursor.Replacement("0") :
                    "hidden_api_policy".equals(name) ? new SettingsCursor.Replacement(null) : null)) {
                checks.put("projection_"+p, out.getColumnCount() == visible && out.getCount() == 3);
                boolean cells = true;
                while(out.moveToNext()) for(int i=0;i<visible;i++) {
                    cells &= out.getColumnName(i).equals(projections[p][i]);
                    if ("value".equals(out.getColumnName(i))) {
                        String expected = out.getPosition()==0 ? "0" : out.getPosition()==1 ? "1" : null;
                        cells &= java.util.Objects.equals(expected, out.getString(i));
                    }
                }
                checks.put("cells_"+p,cells);
                checks.put("position_"+p,source.getPosition()==1);
                checks.put("extras_"+p,"preserved".equals(out.getExtras().getString("test")));
            }
            source.close();
        }
        MatrixCursor typed = new MatrixCursor(new String[]{"value", "name", "int", "float", "blob", "null"});
        typed.addRow(new Object[]{"1", "adb_enabled", 9223372036854775806L, 1.25d, new byte[]{0,1,-1}, null});
        try(MatrixCursor out = SettingsCursor.copy(typed,6,null,n->new SettingsCursor.Replacement("0"))) {
            out.moveToFirst();
            checks.put("typed_integer",out.getType(2)==Cursor.FIELD_TYPE_INTEGER && out.getLong(2)==9223372036854775806L);
            checks.put("typed_float",out.getType(3)==Cursor.FIELD_TYPE_FLOAT && out.getDouble(3)==1.25d);
            checks.put("typed_blob",java.util.Arrays.equals(out.getBlob(4),new byte[]{0,1,-1}));
            checks.put("typed_null",out.isNull(5));
        }
        try(MatrixCursor empty = new MatrixCursor(new String[]{"value"});
            MatrixCursor out = SettingsCursor.copy(empty,1,"adb_enabled",n->new SettingsCursor.Replacement("0"))) {
            checks.put("empty_stays_empty",out.getCount()==0);
        }
        try(MatrixCursor out=SettingsCursor.copy(typed,1,"adb_enabled",n->new SettingsCursor.Replacement("0"))) {
            out.moveToFirst();checks.put("uri_value_only","0".equals(out.getString(0)));
        }
        typed.moveToFirst();
        try { SettingsCursor.copy(typed,6,null,n->{throw new IllegalStateException("test");});
            checks.put("lookup_failure",false);
        } catch(IllegalStateException expected) { checks.put("lookup_failure",typed.getPosition()==0 && !typed.isClosed()); }
        typed.close();
        return checks;
    }
}
