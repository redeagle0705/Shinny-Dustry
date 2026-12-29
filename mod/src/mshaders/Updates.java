package mshaders;

import arc.*;
import arc.scene.ui.layout.*;
import arc.util.*;
import arc.util.serialization.*;
import mindustry.*;
import mindustry.gen.*;
import mindustry.ui.*;
import mindustry.ui.dialogs.*;

/**
 * A line on the main menu when a newer release of this mod is out ("four people asked me for a fix that had been
 * released for days"). The game itself says nothing about new versions of mods.
 *
 * Asks GitHub for the latest release, once every few hours at most, from another thread; without a connection, or
 * when anything goes wrong, nothing is shown. Nothing is downloaded until the player presses "update": then the
 * game's own mod importer does it, the same as its update button in the list of mods. Nothing about the player is sent.
 */
class Updates{
    private static final String repo = "redeagle0705/Shinny-Dustry";
    /** the newest release seen, when that was asked (ms), and the one the player does not want to hear about */
    private static final String latestKey = "mshaders-update-latest", askedKey = "mshaders-update-asked", skipKey = "mshaders-update-skip";
    private static final long every = 6 * 60 * 60 * 1000L;

    private static String mine = "", latest = "";

    static void init(){
        try{
            var mod = Vars.mods.getMod(ShaderMod.class);
            if(mod == null || mod.meta.version == null) return;
            // (test: mshaders-test-oldversion=N - as if this were version 0.0.N)
            int old = Core.settings.getInt("mshaders-test-oldversion", 0);
            mine = old > 0 ? "0.0." + old : plain(mod.meta.version);
            latest = plain(Core.settings.getString(latestKey, ""));
            Vars.ui.menuGroup.fill(t -> {
                t.bottom();
                float[] raised = {-1f};
                t.update(() -> {
                    // a phone held upright: above the game's two buttons in the bottom corners
                    float up = Vars.mobile && Core.graphics.isPortrait() ? 52f : 0f;
                    if(up == raised[0]) return;
                    raised[0] = up;
                    t.marginBottom(up);
                    t.invalidate();
                });
                t.button("", Icon.download, Styles.flatt, 24f, Updates::show).with(b -> b.getLabelCell().padLeft(10f))
                    .update(b -> b.setText(Core.bundle.format("mshaders.update.line", latest)))
                    .height(44f).margin(8f).padBottom(6f).name("mshaders-update");
                t.visible(Updates::wanted);
            });
            ask();
        }catch(Throwable e){
            Log.err("[mshaders] no notice of new versions", e);
        }
    }

    private static boolean on(){
        return Core.settings.getBool(ShaderMod.updatesOn, true);
    }

    private static boolean wanted(){
        // (a phone held sideways with a large interface: no room under the menu's own buttons)
        if(Vars.mobile && !Core.graphics.isPortrait() && Core.graphics.getHeight() / Scl.scl(1f) < 420f) return false;
        return on() && newer(latest, mine) && !latest.equals(Core.settings.getString(skipKey, ""));
    }

    private static void ask(){
        long since = Time.millis() - Core.settings.getLong(askedKey, 0L);
        // (a clock set back: asked "in the future", then ask again)
        if(!on() || since >= 0 && since < every) return;
        Core.settings.put(askedKey, Time.millis());
        Http.get("https://api.github.com/repos/" + repo + "/releases/latest").timeout(10000)
            .error(e -> Core.app.post(() -> {
                Log.info("[mshaders] could not ask for the newest version: @", e.toString());
                // no answer: again in an hour
                Core.settings.put(askedKey, Time.millis() - every + 60 * 60 * 1000L);
            }))
            .submit(r -> {
                String tag = plain(Jval.read(r.getResultAsString()).getString("tag_name", ""));
                if(numbers(tag) == null) return;
                Core.app.post(() -> {
                    latest = tag;
                    Core.settings.put(latestKey, tag);
                    Log.info("[mshaders] newest version @, this one @", latest, mine);
                });
            });
    }

    private static void show(){
        String found = latest;
        var dialog = new BaseDialog("@mshaders.update.title");
        dialog.cont.add(Core.bundle.format("mshaders.update.text", mine, found)).width(Math.min(460f, Core.graphics.getWidth() / Scl.scl(1f) - 40f)).wrap().row();
        var mod = Vars.mods.getMod(ShaderMod.class);
        // (unpacked in a folder, as by those who draw for the mod: the importer would put the release in its place)
        boolean packed = mod != null && mod.file != null && !mod.file.isDirectory();
        dialog.cont.table(t -> {
            t.defaults().size(230f, 54f).pad(4f);
            if(packed) t.button("@mshaders.update.now", Icon.download, () -> {
                dialog.hide();
                // over the list of mods: closing that restarts the game when a mod was changed
                ArtSwitch.unhide();
                Vars.ui.mods.show();
                Vars.ui.mods.githubImportMod(repo, true, null, false);
            }).name("mshaders-update-now").row();
            t.button("@mshaders.update.page", Icon.link, () -> {
                String url = "https://github.com/" + repo + "/releases/latest";
                if(!Core.app.openURI(url)) Core.app.setClipboardText(url);
            }).row();
            t.button("@mshaders.update.skip", Icon.cancel, () -> {
                Core.settings.put(skipKey, found);
                dialog.hide();
            });
        }).padTop(10f);
        dialog.addCloseButton();
        dialog.show();
    }

    private static String plain(String version){
        String v = version == null ? "" : version.trim();
        return v.startsWith("v") ? v.substring(1) : v;
    }

    /** "0.2.13" as numbers; null if it is no such thing. */
    private static int[] numbers(String version){
        if(!version.matches("\\d{1,6}(\\.\\d{1,6}){0,5}")) return null;
        String[] parts = version.split("\\.");
        int[] out = new int[6];
        for(int i = 0; i < parts.length; i++) out[i] = Integer.parseInt(parts[i]);
        return out;
    }

    /** Whether a is a later version than b, number by number (0.2.10 is later than 0.2.9). */
    static boolean newer(String a, String b){
        int[] x = numbers(a), y = numbers(b);
        if(x == null || y == null) return false;
        for(int i = 0; i < x.length; i++) if(x[i] != y[i]) return x[i] > y[i];
        return false;
    }
}
