package dev.nxnative.android;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * SWITCHU(upstream-candidate): a multi-program application's handoff (game.tsv exec_program on). On the console nn::oe::ExecuteProgram(n, parameter) ends this program and
 * starts program n of the same application, which pops the parameter (TryPopLaunchParameter). Here the host writes the request to {@link #request} and exits
 * (dm/host/hle_oe.c, DM_EXEC_REQUEST), and Home, when it is shown again, starts program n: the application's title ID + n, from a .nup beside the game's named with that
 * title ID ([010044700DEB0001]) and its pack (&lt;title ID&gt;-work/android-pack beside it, as pack_android.py writes it), with the parameter (DM_LAUNCH_PARAM), the index
 * it came from (DM_PREV_PROGRAM) and every program's RomFS (DM_ROMFS_PROGRAM_&lt;i&gt;, the indexed MountRom). Assassin's Creed The Rebel Collection: the menu (program 0)
 * starts Black Flag or Rogue in program 1, which goes back to the menu the same way.
 */
final class ExecProgram {
    private ExecProgram() {}

    static final String EXTRA_PARAM = "exec_param", EXTRA_FROM = "exec_from", EXTRA_ROMFS = "exec_romfs";
    private static final String TAG = "nxnative", RETURN_PREFS = "peanuts_game_return";

    static File request(Context c) { return new File(c.getFilesDir(), "exec-request.txt"); }

    /** The game's environment for a start (GameActivity): the request file for a profile with exec_program, and what a handoff passes on */
    static void env(Context c, Intent i, String id, List<String> env) {
        Profile p = Profile.of(id);
        if (p != null && p.execProgram) {
            File r = request(c);
            if (r.isFile() && !r.delete()) Log.w(TAG, "an old program request is left: " + r);
            env.add("DM_EXEC_REQUEST=" + r.getPath());
            env.add("DM_PROGRAM_INDEX=" + programIndex(id));
        }
        String param = i.getStringExtra(EXTRA_PARAM);
        if (param != null) { env.add("DM_LAUNCH_PARAM=" + param); env.add("DM_PREV_PROGRAM=" + i.getIntExtra(EXTRA_FROM, 0)); }
        String romfs = i.getStringExtra(EXTRA_ROMFS);
        if (romfs != null) for (String kv : romfs.split("\n")) { int e = kv.indexOf('='); if (e > 0) env.add("DM_ROMFS_PROGRAM_" + kv.substring(0, e) + "=" + kv.substring(e + 1)); }
    }

    static int programIndex(String titleId) { try { return (int) (Long.parseUnsignedLong(titleId, 16) & 0xFF); } catch (NumberFormatException e) { return 0; } }

    /** Home is shown (MainActivity.onResume): a request the game left starts the program it names, once its process is gone (looked at again for up to 6 s) */
    static void resume(Activity home) { resume(home, 0); }

    private static void resume(Activity home, int tries) {
        File f = request(home);
        if (!f.isFile()) return;
        if (dev.peanuts.GameReturn.processAlive(home, ":game", -1)) {
            if (tries < 30) new Handler(Looper.getMainLooper()).postDelayed(() -> resume(home, tries + 1), 200);
            return;
        }
        Map<String, String> kv = new LinkedHashMap<>();
        try { for (String l : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n")) { int e = l.indexOf('='); if (e > 0) kv.put(l.substring(0, e).trim(), l.substring(e + 1).trim()); } }
        catch (IOException e) { Log.w(TAG, "program request unreadable: " + e); }
        if (!f.delete()) Log.w(TAG, "could not remove the program request " + f);
        SharedPreferences p = home.getSharedPreferences(RETURN_PREFS, Context.MODE_PRIVATE);
        String cur = p.getString("title_id", null), game = p.getString("game", null), name = p.getString("name", "");
        if (cur == null || game == null || !kv.containsKey("index")) { Log.w(TAG, "program request without a game to hand over from: " + kv); return; }
        int index, from;
        try { index = Integer.parseInt(kv.get("index")); from = Integer.parseInt(kv.getOrDefault("from", "0")); } catch (NumberFormatException e) { Log.w(TAG, "program request " + kv); return; }
        long app = Long.parseUnsignedLong(cur, 16) & ~0xFFL;
        String target = String.format(Locale.ROOT, "%016X", app + index);
        File folder = new File(game).getAbsoluteFile().getParentFile();
        Map<Integer, File> programs = programs(folder, app);
        // Program 0 is often the library entry itself (for example, a direct NSP import), not a separate .nup.
        // Prefer the exact title-ID entry from Home; sibling programs that have no Home card still come from their .nup.
        Game listed = null;
        for (Game candidate : Game.load(home)) {
            if (candidate.titleId.equalsIgnoreCase(target)) { listed = candidate; break; }
        }
        File tgame = listed != null ? new File(listed.gameDir) : programs.get(index);
        File tpack = listed != null ? new File(listed.packDir)
                : tgame == null ? null : new File(folder, target + "-work/android-pack");
        String targetName = listed != null ? listed.name : name;
        if (tgame == null || tpack == null || !new File(tpack, "pack.tsv").isFile()) {
            Log.w(TAG, "program " + index + " (" + target + ") asked for, but there is no library entry or .nup with its pack beside " + game);
            android.widget.Toast.makeText(home, targetName + ": the game asked for its program " + index + " (" + target + "), which is not installed beside it", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        StringBuilder romfs = new StringBuilder();
        for (Map.Entry<Integer, File> e : programs.entrySet()) romfs.append(e.getKey()).append('=').append(e.getValue().getPath()).append(":base/romfs\n");
        Intent i = new Intent(home, GameActivity.class).putExtra("title_id", target).putExtra("name", targetName).putExtra("game", tgame.getPath()).putExtra("pack", tpack.getPath())
                .putExtra(EXTRA_PARAM, kv.getOrDefault("param", "")).putExtra(EXTRA_FROM, from).putExtra(EXTRA_ROMFS, romfs.toString());
        Log.i(TAG, "program request: " + cur + " hands over to program " + index + " (" + target + ", " + kv.getOrDefault("param", "").length() / 2 + " bytes of parameter)");
        dev.peanuts.GameReturn.remember(home, target, targetName, tgame.getPath(), tpack.getPath());
        dev.peanuts.Screens.startGame(home, i);
    }

    /** The application's programs in a game folder: each .nup whose name holds [title ID + n] (n 0 to 15), by n */
    private static Map<Integer, File> programs(File folder, long app) {
        Map<Integer, File> out = new LinkedHashMap<>();
        File[] fs = folder == null ? null : folder.listFiles();
        if (fs == null) return out;
        for (int n = 0; n < 16; n++) {
            String tag = String.format(Locale.ROOT, "[%016X]", app + n);
            for (File x : fs) if (x.isFile() && x.getName().endsWith(".nup") && x.getName().toUpperCase(Locale.ROOT).contains(tag)) { out.put(n, x); break; }
        }
        return out;
    }
}
