package com.zimbca.volumebooster;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.audiofx.Equalizer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Presets e configurações da mixagem (equalizador, grave e surround). */
public final class Mix {

    public static final String KEY_MIX_ENABLED = "mix_enabled";
    public static final String KEY_PRESET = "mix_preset";
    public static final String KEY_LEVELS = "mix_levels";   // mB por banda, CSV
    public static final String KEY_BASS = "mix_bass";       // 0..1000
    public static final String KEY_VIRT = "mix_virt";       // 0..1000
    public static final String KEY_USER_PRESETS = "mix_user_presets"; // JSON

    private static final String KEY_BANDS = "eq_centers";   // Hz, CSV
    private static final String KEY_MIN = "eq_min";
    private static final String KEY_MAX = "eq_max";

    public static final String CUSTOM = "Personalizado";

    /** Frequências de referência (Hz) usadas para definir os presets. */
    private static final double[] REF_FREQS = {60, 230, 910, 3600, 14000};

    public static final class Preset {
        public final String name;
        public final float[] db;   // ganho em dB nas frequências de referência
        public final int bass;
        public final int virt;
        public final boolean user;
        public final int[] levels; // só para presets do usuário (mB por banda)

        Preset(String name, float[] db, int bass, int virt) {
            this.name = name; this.db = db; this.bass = bass; this.virt = virt;
            this.user = false; this.levels = null;
        }

        Preset(String name, int[] levels, int bass, int virt) {
            this.name = name; this.db = null; this.bass = bass; this.virt = virt;
            this.user = true; this.levels = levels;
        }
    }

    public static final Preset[] BUILT_IN = {
            new Preset("Normal",        new float[]{0, 0, 0, 0, 0},     0,    0),
            new Preset("Grave forte",   new float[]{6, 4, 0, 0, 1},     600,  0),
            new Preset("Funk / Hip-hop",new float[]{6, 4, 0, 1, 2},     700,  100),
            new Preset("Rock",          new float[]{5, 3, -1, 3, 5},    300,  200),
            new Preset("Pop",           new float[]{-1, 2, 4, 2, -1},   100,  200),
            new Preset("Eletrônica",    new float[]{6, 3, 0, 2, 5},     500,  400),
            new Preset("Sertanejo",     new float[]{3, 2, 2, 3, 2},     300,  150),
            new Preset("Vocal",         new float[]{-2, 0, 4, 3, 0},    0,    0),
            new Preset("Acústico",      new float[]{3, 1, 1, 2, 3},     100,  100),
            new Preset("Clássica",      new float[]{4, 2, -1, 2, 4},    0,    300),
            new Preset("Agudos",        new float[]{-2, -1, 0, 4, 6},   0,    0),
            new Preset("Surround 3D",   new float[]{2, 0, 0, 1, 2},     200,  1000),
    };

    private Mix() { }

    // ---------- Informações das bandas do equalizador do aparelho ----------

    public static final class Bands {
        public final int[] centersHz;
        public final int min, max; // mB

        Bands(int[] c, int min, int max) { centersHz = c; this.min = min; this.max = max; }
    }

    public static void saveBands(Context c, Equalizer eq) {
        try {
            short n = eq.getNumberOfBands();
            StringBuilder sb = new StringBuilder();
            for (short i = 0; i < n; i++) {
                if (i > 0) sb.append(',');
                sb.append(eq.getCenterFreq(i) / 1000);
            }
            short[] r = eq.getBandLevelRange();
            BoostService.prefs(c).edit()
                    .putString(KEY_BANDS, sb.toString())
                    .putInt(KEY_MIN, r[0]).putInt(KEY_MAX, r[1]).apply();
        } catch (Throwable ignored) { }
    }

    public static Bands bands(Context c) {
        SharedPreferences p = BoostService.prefs(c);
        if (!p.contains(KEY_BANDS)) {
            Equalizer tmp = null;
            try {
                tmp = new Equalizer(0, 0);
                saveBands(c, tmp);
            } catch (Throwable ignored) {
            } finally {
                if (tmp != null) tmp.release();
            }
        }
        int[] centers = parse(p.getString(KEY_BANDS, ""));
        if (centers.length == 0) centers = new int[]{60, 230, 910, 3600, 14000};
        return new Bands(centers, p.getInt(KEY_MIN, -1500), p.getInt(KEY_MAX, 1500));
    }

    // ---------- Níveis atuais ----------

    public static int[] levels(Context c, Bands b) {
        int[] l = parse(BoostService.prefs(c).getString(KEY_LEVELS, ""));
        if (l.length != b.centersHz.length) l = levelsFor(BUILT_IN[0], b);
        return l;
    }

    public static void saveLevels(Context c, int[] levels) {
        BoostService.prefs(c).edit().putString(KEY_LEVELS, join(levels)).apply();
    }

    /** Converte um preset (definido em 5 frequências) para as bandas do aparelho. */
    public static int[] levelsFor(Preset p, Bands b) {
        int n = b.centersHz.length;
        int[] out = new int[n];
        if (p.user && p.levels != null && p.levels.length == n) {
            for (int i = 0; i < n; i++) out[i] = clamp(p.levels[i], b);
            return out;
        }
        for (int i = 0; i < n; i++) {
            double f = Math.log10(Math.max(20, b.centersHz[i]));
            double db;
            if (f <= Math.log10(REF_FREQS[0])) {
                db = p.db[0];
            } else if (f >= Math.log10(REF_FREQS[REF_FREQS.length - 1])) {
                db = p.db[p.db.length - 1];
            } else {
                db = p.db[0];
                for (int k = 0; k < REF_FREQS.length - 1; k++) {
                    double a = Math.log10(REF_FREQS[k]), z = Math.log10(REF_FREQS[k + 1]);
                    if (f >= a && f <= z) {
                        double t = (f - a) / (z - a);
                        db = p.db[k] + t * (p.db[k + 1] - p.db[k]);
                        break;
                    }
                }
            }
            out[i] = clamp((int) Math.round(db * 100), b);
        }
        return out;
    }

    public static void applyPreset(Context c, Preset p, Bands b) {
        BoostService.prefs(c).edit()
                .putString(KEY_PRESET, p.name)
                .putString(KEY_LEVELS, join(levelsFor(p, b)))
                .putInt(KEY_BASS, p.bass)
                .putInt(KEY_VIRT, p.virt)
                .apply();
    }

    // ---------- Presets do usuário ----------

    public static List<Preset> userPresets(Context c) {
        List<Preset> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(BoostService.prefs(c).getString(KEY_USER_PRESETS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new Preset(o.getString("name"), parse(o.getString("levels")),
                        o.optInt("bass"), o.optInt("virt")));
            }
        } catch (Throwable ignored) { }
        return list;
    }

    public static void saveUserPreset(Context c, String name, int[] levels, int bass, int virt) {
        List<Preset> list = userPresets(c);
        JSONArray arr = new JSONArray();
        try {
            for (Preset p : list) {
                if (p.name.equalsIgnoreCase(name)) continue; // substitui se já existir
                arr.put(toJson(p.name, p.levels, p.bass, p.virt));
            }
            arr.put(toJson(name, levels, bass, virt));
        } catch (Throwable ignored) { }
        BoostService.prefs(c).edit()
                .putString(KEY_USER_PRESETS, arr.toString())
                .putString(KEY_PRESET, name).apply();
    }

    public static void deleteUserPreset(Context c, String name) {
        JSONArray arr = new JSONArray();
        try {
            for (Preset p : userPresets(c)) {
                if (!p.name.equals(name)) arr.put(toJson(p.name, p.levels, p.bass, p.virt));
            }
        } catch (Throwable ignored) { }
        SharedPreferences.Editor e = BoostService.prefs(c).edit().putString(KEY_USER_PRESETS, arr.toString());
        if (name.equals(BoostService.prefs(c).getString(KEY_PRESET, ""))) e.putString(KEY_PRESET, CUSTOM);
        e.apply();
    }

    private static JSONObject toJson(String name, int[] levels, int bass, int virt) throws Exception {
        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("levels", join(levels));
        o.put("bass", bass);
        o.put("virt", virt);
        return o;
    }

    // ---------- util ----------

    private static int clamp(int v, Bands b) { return Math.max(b.min, Math.min(b.max, v)); }

    static int[] parse(String s) {
        if (s == null || s.isEmpty()) return new int[0];
        String[] parts = s.split(",");
        int[] out = new int[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) out[i] = Integer.parseInt(parts[i].trim());
        } catch (NumberFormatException e) {
            return new int[0];
        }
        return out;
    }

    static String join(int[] v) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(v[i]);
        }
        return sb.toString();
    }
}
