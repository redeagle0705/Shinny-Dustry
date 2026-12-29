package mshaders;

import arc.*;
import arc.math.*;
import arc.struct.*;

/**
 * All the lights in view, put together into groups, so that the light pass gets no more lights than the light limit -
 * and every light still has block shadows, not only the strongest (asked for by the maker: "put all the lights on the
 * screen together into groups, each throwing the shadow most like the shadows there were, and the putting together
 * done smoothly - then honestly nobody would notice").
 *
 * The groups: a tree of squares fixed to the map (not to the screen: moving the camera changes nothing), 16 world
 * units at the bottom, doubling up to 1024; under the smallest square the lights themselves. Each kind of light has a
 * tree of its own: the base's and the shots' (they share the places as before, Scene.pickLights), on the ground and in
 * the air. From the top, the group that is most wrong as one light is split, then the next, until the places are used
 * up ("lightcuts"): how wrong a group is = its strength x how far its lights lie from its middle, plus how much their
 * colours differ. So where there are few lights each stays itself (the same picture as without groups), and in a
 * crowd the lights close together - and the weak ones - go first.
 *
 * One light for a group: at the middle of its lights (by strength), as wide as its widest plus how far they are spread,
 * the colour their mix. Its shadows are those of a light as large as the group is spread: the light shader makes the
 * edges of the shadows softer by that much (u_spread) - the shadows of many lights next to one another, each a little
 * turned, do blur into one soft shadow like that. The blocks of the group's own buildings let its light out
 * (the own-building distance grows by the spread), and the units of a group of units are not in the way of it.
 *
 * Smoothly: a group that was split or put together this frame comes in over a fade (FADE seconds, on dark maps
 * FADE_DARK), and the ones it takes over from go out as it comes. Where lights add up they fade out at once; dark maps
 * keep the brightest light of a pixel, not the sum, so there the old ones shine on in full until the new one is there.
 * A group whose lights nothing fading still shows starts in full: nothing is ever dark in between (covered). A group
 * that loses or gains a light (a unit flying from one square into the next) does not jump: the step is taken away again
 * over SLIDE seconds. The split chosen last frame is kept unless another is clearly more wrong (KEEP).
 */
public class LightClusters{
    static final int LEVELS = 7;
    static final float CELL = 16f, FADE = 0.35f, FADE_DARK = 0.2f, SLIDE = 0.15f, KEEP = 1.5f;
    /** Out of the places, the share left for groups that are still fading out. */
    static final float SPARE = 0.12f;
    /** A group's light: wider than its widest by this much of how far its lights lie from the middle; its strength x this (test keys mshaders-test-clusterwiden, -clusterop). */
    static float CLUSTER_WIDEN = 0.3f, CLUSTER_OP = 0.8f;

    // the tree of this frame: nodes 0 .. nodeCount, with what was added up of their lights
    private int nodeCount;
    private long[] keys = new long[256];
    private int[] parent = new int[256], firstChild = new int[256], nextSibling = new int[256], count = new int[256], light = new int[256];
    // per node: sum of weights; weighted x, y, r, g, b, height; widest radius; strongest opacity; then (second pass) spread
    private float[] sum = new float[256 * 12];
    private static final int W = 0, X = 1, Y = 2, R = 3, G = 4, B = 5, H = 6, WIDE = 7, OP = 8, DEV = 9, CDEV = 10, FAR = 11;
    private final Index index = new Index();

    // the cut: the groups that become lights this frame
    private final IntSeq cut = new IntSeq(), heap = new IntSeq();
    private final LongMap<float[]> states = new LongMap<>();
    private final LongSeq gone = new LongSeq();
    private LongMap<Boolean> lastCut = new LongMap<>(), thisCut = new LongMap<>();
    private LongMap<Boolean> lastSplit = new LongMap<>(), thisSplit = new LongMap<>();
    /** This frame's groups that are fading out: how much of their lights they still show (0..1), and the choice of them. */
    private final LongMap<Float> cover = new LongMap<>();
    private final LongSeq retiring = new LongSeq();
    private float[] strengths = new float[64], sorted = new float[64];

    // what is left over for the lights written out (Scene.pickLights reads it)
    /** The first entry of tap.data written here; before it, lights left as they were. */
    public int first = Integer.MAX_VALUE;
    /** Per light written here: its spread in tiles; and what it sits in for the light shader (NaN: work it out as for any light). */
    public final FloatSeq spreads = new FloatSeq(), codes = new FloatSeq();
    /** For the test kit: lights in view put into groups, and how many lights they became. */
    public int lightsIn, lightsOut, fading;

    private final FloatSeq out = new FloatSeq(), keep = new FloatSeq();
    private long frame = -1;
    /** Lights add up on this map (no lighting rule); on a dark one the brightest of a pixel counts. */
    private boolean adds;

    /** Whether lights are put into groups (the setting; test key mshaders-test-noclusters: never). */
    static boolean on(){
        return Core.settings.getBool(ShaderMod.lightsCluster, false) && !Core.settings.getBool("mshaders-test-noclusters", false);
    }

    /**
     * Puts the lights of tap.data that reach the view (all but plain glows) into groups: the base's into at most
     * baseRoom lights, the shots' into what is left of room. Writes them back into tap.data, after the ones left as
     * they were (out of view, plain).
     */
    public void run(LightTap tap, int room, int baseRoom, float cx, float cy, float hw, float hh){
        long now = Core.graphics.getFrameId();
        if(now == frame) return;
        frame = now;
        float dt = Math.min(Core.graphics.getDeltaTime(), 0.1f);
        CLUSTER_WIDEN = Core.settings.getInt("mshaders-test-clusterwiden", 30) / 100f;
        CLUSTER_OP = Core.settings.getInt("mshaders-test-clusterop", 80) / 100f;
        adds = !tap.gameLighting();
        int unitsIn = 0;
        float[] d = tap.data.items;
        int n = tap.data.size / LightTap.stride, st = LightTap.stride;
        nodeCount = 0;
        index.clear();
        keep.clear();
        lightsIn = 0;
        // the trees
        for(int i = 0; i < n; i++){
            int o = i * st;
            float r = d[o + 2], reach = r * 2.8f;
            boolean inView = Math.abs(d[o] - cx) < hw + reach && Math.abs(d[o + 1] - cy) < hh + reach;
            float w = r * d[o + 6];
            if(!inView || d[o + 8] > 1.5f || !(w > 0f)){
                keep.addAll(d, o, st);
                continue;
            }
            lightsIn++;
            int group = d[o + 8] > 0.5f ? 1 : 0, air = d[o + 7] > 0f ? 1 : 0, hue = hueOf(d[o + 3], d[o + 4], d[o + 5]);
            int at = -1;
            for(int level = LEVELS - 1; level >= 0; level--){
                float size = CELL * (1 << level);
                long key = key(level, group, air, hue, (int)Math.floor(d[o] / size), (int)Math.floor(d[o + 1] / size));
                at = node(key, at, -1);
                add(at, d, o, w);
            }
            // the light itself, under the smallest square (known by what gives it, else by its place)
            int id = tap.stableId(d[o], d[o + 1]);
            if(group == 1 && id != 0) unitsIn++;
            long own = (15L << 60) | ((long)group << 59) | ((long)air << 58) | ((long)hue << 55) | ((id != 0 ? id : Float.floatToIntBits(d[o]) * 31 + Float.floatToIntBits(d[o + 1])) & 0xffffffffL);
            int leaf = node(own, at, i);
            add(leaf, d, o, w);
        }
        // the middle of every group, then how far its lights lie from it and how much their colours differ
        for(int k = 0; k < nodeCount; k++){
            int s = k * 12;
            float wt = sum[s + W];
            for(int c = X; c <= H; c++) sum[s + c] /= wt;
            sum[s + DEV] = sum[s + CDEV] = sum[s + FAR] = 0f;
        }
        for(int k = 0; k < nodeCount; k++){
            if(light[k] < 0) continue;
            int o = light[k] * st;
            float w = d[o + 2] * d[o + 6];
            for(int p = parent[k]; p >= 0; p = parent[p]){
                int s = p * 12;
                float dist = Mathf.dst(d[o], d[o + 1], sum[s + X], sum[s + Y]);
                sum[s + DEV] += w * dist;
                sum[s + CDEV] += w * (Math.abs(d[o + 3] - sum[s + R]) + Math.abs(d[o + 4] - sum[s + G]) + Math.abs(d[o + 5] - sum[s + B]));
                sum[s + FAR] = Math.max(sum[s + FAR], dist + d[o + 2]);
            }
        }
        for(int k = 0; k < nodeCount; k++){
            int s = k * 12;
            sum[s + DEV] /= sum[s + W];
            sum[s + CDEV] /= sum[s + W];
        }

        // the cut: base first, then the shots in what is left; a little kept for groups fading out
        cut.clear();
        thisCut.clear();
        thisSplit.clear();
        int usable = Math.max(room - Math.max((int)(room * SPARE), 2), 1);
        // (The base's share is the same whether anything is firing or not. It used to get what the shots left, so with the
        // limit at 64 it had anything from 56 to 64 places, another number with every shot that came or went - and each
        // time groups of the base were split or put together again: its lights blinked with the shooting.)
        int baseUsable = Math.min(Math.max(baseRoom - Math.max((int)(baseRoom * SPARE), 1), 1), usable);
        cutGroup(tap, 1, baseUsable);
        cutGroup(tap, 0, Math.max(usable - cut.size, 1));

        // the lights: last frame's groups that are still there but no longer in the cut, fading out; then the cut, smoothed
        out.clear();
        spreads.clear();
        codes.clear();
        for(int c = 0; c < cut.size; c++) thisCut.put(keys[cut.get(c)], true);
        fadeOut(tap, d, dt, room - cut.size);
        for(int c = 0; c < cut.size; c++){
            int k = cut.get(c);
            float[] s = states.get(keys[k]);
            boolean fresh = s == null;
            if(fresh){
                s = new float[STATE];
                states.put(keys[k], s);
            }
            // where lights add up: just what the ones going out leave to it, so together they are always one light; on a
            // dark map it comes in under the old ones while they shine in full, and is there in full as soon as they do not
            float over = covered(k);
            s[ALPHA] = adds ? 1f - over : over >= 0.99f ? Math.min(s[ALPHA] + dt / FADE_DARK, 1f) : 1f;
            s[RETIRE] = 0f;
            emit(tap, d, k, s, fresh, dt);
        }
        // the cut of this frame is the one the next frame takes over from (fading groups included)
        var t = lastCut;
        lastCut = thisCut;
        thisCut = t;
        var u = lastSplit;
        lastSplit = thisSplit;
        thisSplit = u;

        lightsOut = out.size / st;
        // (LightTap.mergeUnits is not run then: whether a swarm is in view - Scene.swarm - goes by this)
        tap.mergeUnitsSeen = unitsIn;
        tap.data.clear();
        tap.data.addAll(keep);
        first = tap.data.size / st;
        tap.data.addAll(out);
    }

    /** Writes the groups that others took over from, at most "left" of them, and notes how much of their lights they still show (cover). */
    private void fadeOut(LightTap tap, float[] d, float dt, int left){
        cover.clear();
        retiring.clear();
        fading = 0;
        for(var e : states){
            if(thisCut.containsKey(e.key)) continue;
            int k = index.get(e.key, -1);
            float[] s = e.value;
            // gone with its lights (out of view, or its last light moved on): no light, at once
            if(k < 0 || !lastCut.containsKey(e.key) && s[RETIRE] <= 0f){
                gone.add(e.key);
                continue;
            }
            boolean before = s[RETIRE] > 0f;
            s[RETIRE] += dt;
            // (it fades from as far as it had come in; back in the cut, it goes on from there)
            if(adds || s[RETIRE] >= FADE_DARK) s[ALPHA] -= dt / (adds ? FADE : FADE_DARK);
            if(s[ALPHA] <= 0.02f){
                gone.add(e.key);
                continue;
            }
            if(strengths.length <= retiring.size) strengths = java.util.Arrays.copyOf(strengths, strengths.length * 2);
            // (more than there are places: the ones already fading first, then the strongest; what one left out no longer
            // shows, the ones that take over from it show at once - covered)
            strengths[retiring.size] = sum[k * 12 + W] / (1f + sum[k * 12 + W]) + (before ? 1f : 0f);
            retiring.add(e.key);
        }
        float least = -1f;
        if(retiring.size > left && left > 0){
            if(sorted.length < retiring.size) sorted = new float[strengths.length];
            System.arraycopy(strengths, 0, sorted, 0, retiring.size);
            java.util.Arrays.sort(sorted, 0, retiring.size);
            least = sorted[retiring.size - left];
        }
        for(int i = 0; i < retiring.size; i++){
            long key = retiring.get(i);
            if(fading >= left || strengths[i] < least){
                gone.add(key);
                continue;
            }
            float[] s = states.get(key);
            fading++;
            thisCut.put(key, true);
            cover.put(key, s[ALPHA]);
            emit(tap, d, index.get(key, -1), s, false, dt);
        }
        for(int g = 0; g < gone.size; g++) states.remove(gone.get(g));
        gone.clear();
    }

    /**
     * How much of the light of a group is still shown by the ones it takes over from (0..1): ones over it (it was split)
     * and groups under it, by their share of its lights (they were put together) - all of them, as there can be several
     * when groups are split again while the last ones still fade. Where lights add up their sum, else the brightest.
     * Nothing if it only came into view, if there was no place for the old ones to fade out in, or if they went with
     * their lights. (A shot has no name but its place, so it is new in every frame: it follows the fading of the group it
     * came out of. It had started from nothing in each frame, dark until that group was gone.)
     */
    private float covered(int k){
        if(cover.size == 0) return 0f;
        float all = coveredUnder(k) / Math.max(sum[k * 12 + W], 0.0001f);
        for(int p = parent[k]; p >= 0; p = parent[p]){
            Float over = cover.get(keys[p]);
            if(over != null) all = adds ? all + over : Math.max(all, over);
        }
        return Mathf.clamp(all);
    }

    private float coveredUnder(int k){
        float all = 0f;
        for(int c = firstChild[k]; c >= 0; c = nextSibling[c]){
            Float over = cover.get(keys[c]);
            float own = over == null ? 0f : over * sum[c * 12 + W], under = coveredUnder(c);
            all += adds ? own + under : Math.max(own, under);
        }
        return all;
    }

    /** A group's state: the light written last (0..8), how far it has faded in, how long since another took over, how many lights it had, and the step being taken away (x, y, radius). */
    private static final int STATE = 15, ALPHA = 9, RETIRE = 10, COUNT = 11, CORR = 12;

    /** Writes the light of group k: smoothed by its state (s[0..8] the light last written), times how far it has faded in. */
    private void emit(LightTap tap, float[] d, int k, float[] s, boolean fresh, float dt){
        int st = LightTap.stride, b = k * 12;
        float x, y, r, cr, cg, cb, op, h, spread, code;
        if(light[k] >= 0 && count[k] == 1){
            // a single light: as it was
            int o = light[k] * st;
            x = d[o]; y = d[o + 1]; r = d[o + 2]; cr = d[o + 3]; cg = d[o + 4]; cb = d[o + 5]; op = d[o + 6]; h = d[o + 7];
            spread = 0f;
            code = Float.NaN;
        }else{
            x = sum[b + X];
            y = sum[b + Y];
            float dev = sum[b + DEV];
            // dark maps keep the brightest light of a pixel, not the sum: the lights of a group lit only the union of
            // their own circles, each no brighter than the strongest - so the group's light is not made stronger, and
            // only a little wider than its widest (a wider, boosted light lit the whole base brighter than before)
            // (lights on the very same spot share a leaf, which has no FAR: they are as wide as the widest)
            r = light[k] >= 0 ? sum[b + WIDE] : Math.min(sum[b + WIDE] + dev * CLUSTER_WIDEN, sum[b + FAR]);
            cr = sum[b + R]; cg = sum[b + G]; cb = sum[b + B];
            op = Math.min(sum[b + OP] * CLUSTER_OP, 1f);
            h = sum[b + H];
            spread = dev / 8f;
            code = Float.NaN;
        }
        // a group that lost or gained a light: no jump - the step is taken away again over SLIDE seconds
        float decay = (float)Math.exp(-dt / SLIDE);
        if(!fresh && s[COUNT] != count[k]){
            // what the light was minus what it would be now
            s[CORR] = s[0] - x;
            s[CORR + 1] = s[1] - y;
            s[CORR + 2] = s[2] - r;
        }
        s[COUNT] = count[k];
        float ox = x + s[CORR], oy = y + s[CORR + 1], or = Math.max(r + s[CORR + 2], 1f);
        for(int c = 0; c < 3; c++) s[CORR + c] *= decay;
        s[0] = ox; s[1] = oy; s[2] = or; s[3] = cr; s[4] = cg; s[5] = cb; s[6] = op; s[7] = h; s[8] = spread;
        int group = (int)(keys[k] >>> 59 & 1L);
        out.add(ox, oy, or, cr);
        out.add(cg, cb, op * s[ALPHA], h);
        out.add(group == 1 ? 1f : 0f);
        spreads.add(spread);
        if(!(light[k] >= 0 && count[k] == 1)){
            // what the group sits in: for buildings, their own blocks out to the spread; for units, as wide as the group
            float spreadWu = sum[b + DEV] + 4f;
            if(h > 0f) code = 1000f + Math.min(h, 99f) + 100f * Math.min((float)Math.floor(spreadWu + 4f), 80f);
            else{
                float own = Scene.lampCode(x, y);
                code = own > 0f ? Math.min((own % 100f) + spreadWu / 8f, 99f) + (own >= 100f ? 100f : 0f) : -(spreadWu + 4f);
            }
        }
        codes.add(code);
    }


    /** Splits the groups of that kind (base 1, shots 0) from the top until "room" lights. */
    private void cutGroup(LightTap tap, int group, int room){
        heap.clear();
        int start = cut.size;
        for(int k = 0; k < nodeCount; k++){
            if(parent[k] < 0 && (int)(keys[k] >>> 59 & 1L) == group) push(descend(k));
        }
        int used = heap.size;
        while(heap.size > 0){
            int k = pop();
            int kids = 0;
            for(int c = firstChild[k]; c >= 0; c = nextSibling[c]) kids++;
            // (a few places are only for groups split before: a place that comes free and goes again, at the very limit,
            // would else split a group and put it together again each time)
            int most = lastSplit.containsKey(keys[k]) ? room : room - Math.max(room / 12, 2);
            if(kids == 0 || used + kids - 1 > most){
                cut.add(k);
                continue;
            }
            thisSplit.put(keys[k], true);
            used += kids - 1;
            for(int c = firstChild[k]; c >= 0; c = nextSibling[c]) push(descend(c));
        }
        // more kinds of light than places (a very low limit): the strongest have them, the rest are plain glow
        while(cut.size - start > room){
            int weakest = start;
            for(int c = start + 1; c < cut.size; c++) if(weaker(cut.get(c), cut.get(weakest))) weakest = c;
            plainUnder(tap, cut.removeIndex(weakest));
        }
    }

    private boolean weaker(int a, int b){
        float wa = sum[a * 12 + W] * (lastCut.containsKey(keys[a]) ? 1.15f : 1f), wb = sum[b * 12 + W] * (lastCut.containsKey(keys[b]) ? 1.15f : 1f);
        return wa != wb ? wa < wb : keys[a] < keys[b];
    }

    private void plainUnder(LightTap tap, int k){
        // (shown in full as plain glow: its old light does not fade out on top of it)
        states.remove(keys[k]);
        if(light[k] >= 0){
            keep.addAll(tap.data.items, light[k] * LightTap.stride, LightTap.stride);
            keep.items[keep.size - LightTap.stride + 8] = LightTap.plain;
        }
        for(int c = firstChild[k]; c >= 0; c = nextSibling[c]) plainUnder(tap, c);
    }

    /** Down a chain of groups with one child each (splitting those costs nothing). */
    private int descend(int k){
        while(firstChild[k] >= 0 && nextSibling[firstChild[k]] < 0){
            thisSplit.put(keys[k], true);
            k = firstChild[k];
        }
        return k;
    }

    private float error(int k){
        if(light[k] >= 0 || firstChild[k] < 0) return -1f;
        int s = k * 12;
        float e = sum[s + W] * (sum[s + DEV] + 24f * sum[s + CDEV]);
        return lastSplit.containsKey(keys[k]) ? e * KEEP : e;
    }

    // a heap of nodes, the most wrong on top
    private void push(int k){
        heap.add(k);
        int i = heap.size - 1;
        float e = error(k);
        while(i > 0){
            int p = (i - 1) / 2;
            if(error(heap.get(p)) >= e) break;
            heap.set(i, heap.get(p));
            i = p;
        }
        heap.set(i, k);
    }

    private int pop(){
        int top = heap.get(0), last = heap.pop();
        if(heap.size == 0) return top;
        int i = 0;
        float e = error(last);
        while(true){
            int a = i * 2 + 1, b = a + 1;
            if(a >= heap.size) break;
            int c = b < heap.size && error(heap.get(b)) > error(heap.get(a)) ? b : a;
            if(error(heap.get(c)) <= e) break;
            heap.set(i, heap.get(c));
            i = c;
        }
        heap.set(i, last);
        return top;
    }

    private static long key(int level, int group, int air, int hue, int gx, int gy){
        return ((long)level << 60) | ((long)group << 59) | ((long)air << 58) | ((long)hue << 55) | ((gx & 0x7ffffffL) << 27) | (gy & 0x7ffffffL);
    }


    /**
     * Lights are only put together with lights of about the same colour: one of six sixths of the colour wheel, or
     * "white" for one with little colour. (At first any colours were mixed: the orange of the smelters and the blue of
     * the menders came out one pale pink over the whole base.)
     */
    static int hueOf(float r, float g, float b){
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        if(max <= 0.0001f || max - min < 0.25f * max) return 6;
        float h;
        if(max == r) h = (g - b) / (max - min);
        else if(max == g) h = 2f + (b - r) / (max - min);
        else h = 4f + (r - g) / (max - min);
        if(h < 0f) h += 6f;
        return Math.min((int)h, 5);
    }

    private int node(long key, int parentNode, int lightIndex){
        int k = index.get(key, -1);
        if(k >= 0) return k;
        k = nodeCount++;
        if(k >= keys.length) grow();
        keys[k] = key;
        parent[k] = parentNode;
        firstChild[k] = -1;
        nextSibling[k] = -1;
        count[k] = 0;
        light[k] = lightIndex;
        java.util.Arrays.fill(sum, k * 12, k * 12 + 12, 0f);
        if(parentNode >= 0){
            nextSibling[k] = firstChild[parentNode];
            firstChild[parentNode] = k;
        }
        index.put(key, k);
        return k;
    }

    private void add(int k, float[] d, int o, float w){
        int s = k * 12;
        count[k]++;
        sum[s + W] += w;
        sum[s + X] += w * d[o];
        sum[s + Y] += w * d[o + 1];
        sum[s + R] += w * d[o + 3];
        sum[s + G] += w * d[o + 4];
        sum[s + B] += w * d[o + 5];
        sum[s + H] += w * d[o + 7];
        sum[s + WIDE] = Math.max(sum[s + WIDE], d[o + 2]);
        sum[s + OP] = Math.max(sum[s + OP], d[o + 6]);
    }

    private void grow(){
        int m = keys.length * 2;
        keys = java.util.Arrays.copyOf(keys, m);
        parent = java.util.Arrays.copyOf(parent, m);
        firstChild = java.util.Arrays.copyOf(firstChild, m);
        nextSibling = java.util.Arrays.copyOf(nextSibling, m);
        count = java.util.Arrays.copyOf(count, m);
        light = java.util.Arrays.copyOf(light, m);
        sum = java.util.Arrays.copyOf(sum, m * 12);
    }

    /** Node of each key this frame: open addressing, long keys, no boxing (the game's library has no such map). */
    private static final class Index{
        long[] keys = new long[1024];
        int[] values = new int[1024];
        boolean[] used = new boolean[1024];
        int size;

        void clear(){
            java.util.Arrays.fill(used, false);
            size = 0;
        }

        int get(long key, int none){
            int mask = keys.length - 1, i = hash(key) & mask;
            while(used[i]){
                if(keys[i] == key) return values[i];
                i = (i + 1) & mask;
            }
            return none;
        }

        void put(long key, int value){
            if(size * 2 >= keys.length) rehash();
            int mask = keys.length - 1, i = hash(key) & mask;
            while(used[i]){
                if(keys[i] == key){
                    values[i] = value;
                    return;
                }
                i = (i + 1) & mask;
            }
            used[i] = true;
            keys[i] = key;
            values[i] = value;
            size++;
        }

        private void rehash(){
            long[] k = keys;
            int[] v = values;
            boolean[] u = used;
            keys = new long[k.length * 2];
            values = new int[k.length * 2];
            used = new boolean[k.length * 2];
            size = 0;
            for(int i = 0; i < k.length; i++) if(u[i]) put(k[i], v[i]);
        }

        private static int hash(long key){
            long h = key * 0x9e3779b97f4a7c15L;
            return (int)(h ^ (h >>> 32));
        }
    }
}
