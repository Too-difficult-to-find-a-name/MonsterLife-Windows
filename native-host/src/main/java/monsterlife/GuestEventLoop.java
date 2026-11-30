package monsterlife;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;

/** Host jobs never execute ARM. Their completions enter a single owner at safe points. */
public final class GuestEventLoop implements AutoCloseable {
    public interface Handle { boolean cancel(); boolean isDone(); }
    public record Outcome<T>(T value,Throwable error,boolean timedOut,boolean cancelled) {
        public boolean succeeded(){return error==null&&!timedOut&&!cancelled;}
    }
    private final Thread owner=Thread.currentThread();
    private final LongSupplier clock;
    private final ExecutorService worker;
    private final PriorityQueue<Event> events=new PriorityQueue<>(Comparator.comparingLong((Event e)->e.when).thenComparingLong(e->e.order));
    private final Set<Job<?>> jobs=new HashSet<>();
    private long serial,submitted,completed,cancelled,timeouts,delivered;
    private int guestDepth;
    private boolean draining;
    private volatile boolean closed;
    private record Event(long when,long order,String name,Runnable action,AtomicBoolean cancelled){}
    public GuestEventLoop(){this(()->System.nanoTime()/1_000_000L,Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"android-service-worker");t.setDaemon(true);return t;}));}
    GuestEventLoop(LongSupplier clock,ExecutorService worker){this.clock=clock;this.worker=worker;}
    public long nowMillis(){return clock.getAsLong();}
    public void assertOwnerThread(){if(Thread.currentThread()!=owner)throw new IllegalStateException("Guest event loop accessed outside its owner thread");}
    private void requireOpen(){if(closed)throw new IllegalStateException("Guest event loop is closed");}
    private synchronized Handle enqueue(String name,long when,Runnable action){
        requireOpen();AtomicBoolean cancelled=new AtomicBoolean();
        Event event=new Event(when,++serial,name,action,cancelled);events.add(event);notifyAll();
        return new Handle(){
            public boolean cancel(){synchronized(GuestEventLoop.this){boolean result=cancelled.compareAndSet(false,true);events.remove(event);return result;}}
            public boolean isDone(){return cancelled.get();}
        };
    }
    public Handle schedule(String name,long delayMillis,Runnable ownerAction){
        assertOwnerThread();if(delayMillis<0)throw new IllegalArgumentException("Negative event delay");
        StartupTrace.record("event_scheduled","name",name,"delay_ms",delayMillis);
        return enqueue(name,Math.addExact(nowMillis(),delayMillis),ownerAction);
    }
    /** Queue native UI work from a host input thread for the next guest safe point. */
    public Handle post(String name,Runnable ownerAction){
        Objects.requireNonNull(ownerAction);
        StartupTrace.record("event_posted","name",name,"source_thread",Thread.currentThread().getName());
        return enqueue(name,nowMillis(),ownerAction);
    }
    private final class Job<T> implements Handle {
        final String name;final Consumer<Outcome<T>> callback;final long deadline;
        final AtomicBoolean settled=new AtomicBoolean();volatile Future<?> future;volatile boolean stopWorker;Handle timeout;
        Job(String name,long deadline,Consumer<Outcome<T>> callback){this.name=name;this.deadline=deadline;this.callback=callback;}
        boolean settle(Outcome<T> result){
            synchronized(GuestEventLoop.this){
                if(!settled.compareAndSet(false,true))return false;
                jobs.remove(this);if(timeout!=null)timeout.cancel();
                stopWorker=result.timedOut()||result.cancelled();
                if(result.timedOut()){timeouts++;if(future!=null)future.cancel(true);}
                if(result.cancelled()){cancelled++;if(future!=null)future.cancel(true);}
                completed++;
                if(!closed)enqueue(name+".completion",nowMillis(),()->{
                    StartupTrace.record("async_completion","name",name,"timed_out",result.timedOut(),"cancelled",result.cancelled(),
                        "error_type",result.error()==null?null:result.error().getClass().getName());
                    callback.accept(result);
                });
                return true;
            }
        }
        public boolean cancel(){return settle(new Outcome<>(null,null,false,true));}
        public boolean isDone(){return settled.get();}
    }
    /** A zero timeout means no API deadline; the process watchdog remains separate. */
    public <T> Handle submit(String name,Callable<T> work,Duration timeout,Consumer<Outcome<T>> callback){
        assertOwnerThread();requireOpen();Objects.requireNonNull(work);Objects.requireNonNull(callback);
        long millis=timeout.toMillis();if(millis<0)throw new IllegalArgumentException("Negative timeout");
        Job<T> job=new Job<>(name,millis==0?Long.MAX_VALUE:Math.addExact(nowMillis(),millis),callback);
        synchronized(this){jobs.add(job);submitted++;}
        if(millis>0)job.timeout=schedule(name+".timeout",millis,()->job.settle(new Outcome<>(null,new TimeoutException(name),true,false)));
        try {
            job.future=worker.submit(()->{
                try{
                    T value=work.call();
                    if(nowMillis()>=job.deadline)job.settle(new Outcome<>(null,new TimeoutException(name),true,false));
                    else job.settle(new Outcome<>(value,null,false,false));
                }catch(Throwable failure){
                    if(nowMillis()>=job.deadline)job.settle(new Outcome<>(null,new TimeoutException(name),true,false));
                    else job.settle(new Outcome<>(null,failure,false,false));
                }
            });
            if(job.stopWorker&&job.future!=null)job.future.cancel(true);
        }catch(RuntimeException failure){job.settle(new Outcome<>(null,failure,false,false));throw failure;}
        StartupTrace.record("async_submitted","name",name,"timeout_ms",millis,"worker","android-service-worker");
        return job;
    }
    public Handle submit(String name,Runnable work,Runnable completion){
        return submit(name,()->{work.run();return null;},Duration.ZERO,result->{
            if(!result.succeeded())throw new IllegalStateException("Asynchronous job failed: "+name,result.error());
            completion.run();
        });
    }
    /** Only the owner may enter guest code; never while another ARM call is active. */
    public void invokeGuest(String name,Runnable action){
        assertOwnerThread();requireOpen();if(guestDepth!=0)throw new IllegalStateException("Nested ARM entry: "+name);
        guestDepth++;
        try{StartupTrace.check();action.run();StartupTrace.check();}
        catch(RuntimeException failure){StartupTrace.latch(failure);throw failure;}
        finally{guestDepth--;}
    }
    public int drainDue(){
        assertOwnerThread();requireOpen();
        if(guestDepth!=0||draining)throw new IllegalStateException("Callbacks require a non-reentrant guest safe point");
        draining=true;int count=0;
        try{
            while(true){
                Event event;
                synchronized(this){event=events.peek();if(event==null||event.when>nowMillis())return count;events.remove();}
                if(!event.cancelled.compareAndSet(false,true))continue;
                if(++count>10000)throw new IllegalStateException("Event storm at guest safe point");
                StartupTrace.check();event.action.run();StartupTrace.check();delivered++;
            }
        }catch(RuntimeException failure){StartupTrace.latch(failure);throw failure;}
        finally{draining=false;}
    }
    /** Bounded host wait, waking on completions; does not run guest code itself. */
    public synchronized void waitForWork(long maximumMillis)throws InterruptedException{
        assertOwnerThread();if(maximumMillis<0||maximumMillis>1000)throw new IllegalArgumentException("Wait must be 0..1000 ms");
        if(maximumMillis==0)return;
        long delay=events.isEmpty()?maximumMillis:Math.min(maximumMillis,Math.max(0,events.peek().when-nowMillis()));
        if(delay>0)wait(delay);
    }
    public synchronized Map<String,Object> diagnostics(){return Map.of("submitted",submitted,"completed",completed,"cancelled",cancelled,
        "timeouts",timeouts,"callbacks_delivered",delivered,"pending_jobs",jobs.size(),"pending_events",events.size(),"closed",closed);}
    @Override public void close(){
        assertOwnerThread();synchronized(this){if(closed)return;closed=true;for(Job<?> job:new ArrayList<>(jobs))job.cancel();events.clear();notifyAll();}
        worker.shutdownNow();
    }
}
