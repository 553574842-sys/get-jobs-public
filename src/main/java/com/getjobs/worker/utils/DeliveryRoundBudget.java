package com.getjobs.worker.utils;

/** A cooperative boundary check; never interrupts a click or its receipt verification. */
public final class DeliveryRoundBudget {
    private static final ThreadLocal<State> CURRENT=new ThreadLocal<>();
    private record State(long deadline,boolean[] yielded){}
    public static void begin(){beginMillis(Math.max(10,Integer.getInteger("getjobs.delivery.slice-seconds",45))*1000L);}
    public static void beginMillis(long millis){CURRENT.set(new State(System.nanoTime()+millis*1_000_000L,new boolean[]{false}));}
    public static boolean reached(){var state=CURRENT.get();if(state==null)return false;if(System.nanoTime()>=state.deadline())state.yielded()[0]=true;return state.yielded()[0];}
    public static boolean yielded(){var state=CURRENT.get();return state!=null&&state.yielded()[0];}
    public static void clear(){CURRENT.remove();}
    private DeliveryRoundBudget(){}
}
