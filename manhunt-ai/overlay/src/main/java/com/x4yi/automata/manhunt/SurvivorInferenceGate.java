package com.x4yi.automata.manhunt;
/** Do not queue competing CPU-bound requests inside Ollama. */
final class SurvivorInferenceGate {
    private static final java.util.concurrent.Semaphore SLOT=new java.util.concurrent.Semaphore(1);
    private static final java.util.concurrent.atomic.AtomicInteger WAITERS=new java.util.concurrent.atomic.AtomicInteger();
    static boolean enter(){return WAITERS.get()==0&&SLOT.tryAcquire();}
    static boolean enterDialogue(){WAITERS.incrementAndGet();try{return SLOT.tryAcquire(6,java.util.concurrent.TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();return false;}finally{WAITERS.decrementAndGet();}}
    static void leave(){SLOT.release();}
}
