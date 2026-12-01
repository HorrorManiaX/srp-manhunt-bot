package com.x4yi.automata.manhunt;
/** Do not queue competing CPU-bound requests inside Ollama. */
final class SurvivorInferenceGate {
    private static final java.util.concurrent.Semaphore SLOT=new java.util.concurrent.Semaphore(1);
    static boolean enter(){return SLOT.tryAcquire();}
    static void leave(){SLOT.release();}
}
