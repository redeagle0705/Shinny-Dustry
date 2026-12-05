package mshaders;

import arc.util.*;

/**
 * How crowded it is with shots or explosions: how many have gone off in the last little while. A swarm of zeniths fires
 * a hundred missiles a second, each with its flash, its crescent, its burst and its shock wave - drawn one by one at full
 * strength, together they burnt the picture white and bent everything ("units like zenith should have less", the maker
 * said, with a screenshot of a whole ball of them). Each new one is made weaker the more there were just before it;
 * one big gun alone, or a few together, are left as they are.
 */
class Crowd{
    private final float[] times = new float[128];
    private int next;
    private final float window;

    /** Counts what went off within the last window ticks. */
    Crowd(float window){
        this.window = window;
    }

    /** One more went off now. */
    void add(){
        times[next] = Time.time;
        next = (next + 1) % times.length;
    }

    /** How many went off within the window (up to 128). */
    int count(){
        int n = 0;
        for(float t : times){
            float age = Time.time - t;
            if(t != 0f && age >= 0f && age < window) n++;
        }
        return n;
    }

    /** How strong a new one is: 1 for the first few, then less and less (about a third with 30 in the window). */
    float strength(){
        int n = count();
        return n <= 3 ? 1f : 1f / (float)Math.sqrt(1f + (n - 3) * 0.3f);
    }
}
