package mshaders;

import arc.*;
import arc.func.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.entities.Effect.*;
import mindustry.game.EventType.*;
import mindustry.graphics.*;

/**
 * Lightning: every bolt the game makes (arc turrets, the frags of a lancer's shot, shocked units, other mods' weapons -
 * all go through Lightning.create, which shows the bolt with the effect Fx.lightning: a line through a list of points,
 * gone in ten ticks). Its drawing is wrapped, one setting with three ways (the maker: "original / hybrid / all our own"):
 *
 *   0 original  as the game draws it;
 *   1 hybrid    the game's bolt, and over it: a soft glow, a flash of light on the ground along it (the blocks around
 *               catch it and throw shadows), and a faint afterimage that lingers after the bolt is gone;
 *   2 own       our own bolt in place of the game's - on the same points (where it went and what it hit is what the
 *               player reads) in the same colour: jagged between the points and flickering, a white-hot core, tapering
 *               from where it started, short forks and sparks where it ends; with the same flash and afterimage.
 *
 * The particle settings to come (lasers, bullets, liquids) are to work the same way.
 */
public class Sparks{
    /** How long the game's bolt lasts, ticks (Fx.lightning). */
    private static final float boltLife = 10f;
    /** How long a bolt lasts with the afterimage, ticks. */
    private static final float withAfter = 26f;

    private static Effect effect;
    private static Cons<EffectContainer> original;
    private static final Rand rand = new Rand();
    private static final Color tmp = new Color(), core = new Color();
    private static final FloatSeq px = new FloatSeq(), py = new FloatSeq();

    /** 0 original, 1 hybrid, 2 own. */
    static int mode(){
        return Mathf.clamp(Core.settings.getInt(ShaderMod.lightningMode, 1), 0, 2);
    }

    public static boolean install(){
        effect = Fx.lightning;
        if(effect == null) return false;
        original = effect.renderer;
        effect.renderer = Sparks::draw;
        // the effect's life is taken when a bolt is made: longer while there is an afterimage to show
        Events.run(Trigger.update, () -> effect.lifetime = mode() == 0 ? boltLife : withAfter);
        return true;
    }

    private static void draw(EffectContainer e){
        int mode = mode();
        if(mode == 0 || !(e.data instanceof Seq<?> data) || data.size < 2 || !(data.first() instanceof Vec2)){
            // (a bolt made while the setting said "original" lives ten ticks: scaled() leaves it as it was)
            e.scaled(boltLife, original);
            return;
        }
        @SuppressWarnings("unchecked")
        Seq<Vec2> points = (Seq<Vec2>)data;
        Color color = e.color == null ? Pal.lancerLaser : e.color;
        if(e.time < boltLife){
            float fin = e.time / boltLife, fout = 1f - fin;
            if(mode == 1){
                glow(points, color, fout, 1f);
                e.scaled(boltLife, original);
            }else{
                own(e, points, color, fin, fout);
            }
            flash(points, color, fout);
        }else{
            afterimage(points, color, (e.time - boltLife) / (e.lifetime - boltLife));
        }
    }

    /** A soft glow along the bolt: wide, faint strokes added on top of what is there (the bloom spreads it further). */
    private static void glow(Seq<Vec2> points, Color color, float fout, float strength){
        // (just under the bolts: the additive glows sort together, one change of blending for them all)
        float z = Draw.z();
        Draw.z(z - 0.01f);
        Draw.blend(Blending.additive);
        for(int pass = 0; pass < 3; pass++){
            // (faint: the game's bloom spreads it further - stronger, the bolt turned into a thick white tube)
            float width = (4f + pass * 4f) * (0.6f + 0.4f * fout);
            Draw.color(color, (0.09f - pass * 0.025f) * fout * strength);
            Lines.stroke(width);
            for(int i = 0; i < points.size - 1; i++){
                Vec2 a = points.get(i), b = points.get(i + 1);
                Lines.line(a.x, a.y, b.x, b.y, false);
            }
            for(Vec2 p : points) Fill.circle(p.x, p.y, width / 2f);
        }
        Draw.blend();
        Draw.z(z);
        Draw.reset();
    }

    /** For a moment the bolt is a light on the ground along its way: a few lights spread over its points. */
    private static void flash(Seq<Vec2> points, Color color, float fout){
        float strength = ShaderMod.percent(ShaderMod.lightningFlash, 100);
        if(strength <= 0f) return;
        int n = points.size, lights = Math.min(5, n);
        tmp.set(color).lerp(Color.white, 0.35f);
        for(int k = 0; k < lights; k++){
            Vec2 p = points.get(lights == 1 ? 0 : Math.round(k * (n - 1) / (float)(lights - 1)));
            Drawf.light(p.x, p.y, 46f * (0.7f + 0.3f * fout), tmp, Mathf.clamp(0.75f * fout * strength));
        }
    }

    /** After the bolt: its path, thin and dim, fading out - the way a bright flash stays in the eye. */
    private static void afterimage(Seq<Vec2> points, Color color, float fin){
        float left = (1f - fin) * (1f - fin);
        if(left <= 0.01f) return;
        float z = Draw.z();
        Draw.z(z - 0.01f);
        Draw.blend(Blending.additive);
        Draw.color(color, 0.30f * left);
        Lines.stroke(1.6f);
        for(int i = 0; i < points.size - 1; i++){
            Vec2 a = points.get(i), b = points.get(i + 1);
            Lines.line(a.x, a.y, b.x, b.y, false);
        }
        Draw.color(color, 0.12f * left);
        Lines.stroke(5f);
        for(int i = 0; i < points.size - 1; i++){
            Vec2 a = points.get(i), b = points.get(i + 1);
            Lines.line(a.x, a.y, b.x, b.y, false);
        }
        Draw.blend();
        Draw.z(z);
        Draw.reset();
    }

    /**
     * Our own bolt: each stretch between two of the game's points broken into a jagged line that is drawn anew every
     * two ticks (a bolt flickers), thick where it started and thinner towards its end; a glow, the coloured body, a
     * white-hot core; a few short forks; sparks where it ends.
     */
    private static void own(EffectContainer e, Seq<Vec2> points, Color color, float fin, float fout){
        // the jagged line, through every one of the game's points
        int flick = (int)(e.time / 2f);
        rand.setSeed(e.id * 7919L + flick * 131L);
        px.clear();
        py.clear();
        for(int i = 0; i < points.size - 1; i++){
            Vec2 a = points.get(i), b = points.get(i + 1);
            float len = a.dst(b);
            int parts = Math.max(1, Math.round(len / 4f));
            float nx = -(b.y - a.y) / Math.max(len, 0.001f), ny = (b.x - a.x) / Math.max(len, 0.001f);
            for(int s = 0; s < parts; s++){
                float t = s / (float)parts;
                // (none at the game's own points: the bolt goes through them)
                float off = s == 0 ? 0f : rand.range(2.2f) * Mathf.slope(t) + rand.range(0.8f);
                px.add(Mathf.lerp(a.x, b.x, t) + nx * off);
                py.add(Mathf.lerp(a.y, b.y, t) + ny * off);
            }
        }
        Vec2 end = points.peek();
        px.add(end.x);
        py.add(end.y);

        glow(points, color, fout, 0.8f);
        int n = px.size;
        // the body, in its colour, then the core: white, and gone first
        core.set(color).lerp(Color.white, 0.15f * fout);
        line(n, core, (2.0f * fout + 0.5f), 0.5f);
        line(n, Color.white, (0.8f * fout + 0.2f) * Mathf.clamp(fout * 1.6f), 0.5f);

        // forks: short, bent, thinner, from a few points along the way, each lasting only the first half of the bolt
        if(fin < 0.6f){
            rand.setSeed(e.id * 31L + flick);
            int forks = Math.min(3, n / 6);
            for(int f = 0; f < forks; f++){
                int at = 2 + rand.random(n - 4);
                float x = px.get(at), y = py.get(at);
                float dir = Angles.angle(px.get(at - 1), py.get(at - 1), px.get(at + 1), py.get(at + 1)) + rand.range(55f);
                float stroke = 1.6f * (1f - fin / 0.6f);
                Draw.color(core);
                Lines.stroke(stroke);
                for(int s = 0; s < 3; s++){
                    float step = rand.random(3f, 6f);
                    dir += rand.range(30f);
                    float nx2 = x + Angles.trnsx(dir, step), ny2 = y + Angles.trnsy(dir, step);
                    Lines.line(x, y, nx2, ny2, false);
                    x = nx2;
                    y = ny2;
                    Lines.stroke(Lines.getStroke() * 0.7f);
                }
            }
        }

        // sparks where it ends (what it struck)
        rand.setSeed(e.id * 977L);
        Draw.color(Color.white, color, fin);
        Lines.stroke(1.1f * fout + 0.3f);
        for(int s = 0; s < 6; s++){
            float dir = rand.random(360f), reach = (2f + rand.random(9f)) * Interp.pow2Out.apply(fin);
            float x = end.x + Angles.trnsx(dir, reach), y = end.y + Angles.trnsy(dir, reach);
            Lines.lineAngle(x, y, dir, 2.5f * fout + 0.5f);
        }
        Draw.reset();
    }

    /** The jagged line, thickest where it started and thinner towards its end. */
    private static void line(int n, Color color, float stroke, float least){
        Draw.color(color);
        for(int i = 0; i < n - 1; i++){
            float t = i / (float)Math.max(n - 2, 1);
            Lines.stroke(stroke * Mathf.lerp(1f, least, t));
            Lines.line(px.get(i), py.get(i), px.get(i + 1), py.get(i + 1), false);
            Fill.circle(px.get(i + 1), py.get(i + 1), Lines.getStroke() / 2f);
        }
    }
}
