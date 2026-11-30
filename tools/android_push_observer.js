// Observational wrappers: every original method is called once with unchanged arguments.
// Strings/credentials/Bundle payload values are deliberately not captured.
'use strict';
const start=Date.now();
function event(kind,data){send(Object.assign({kind:kind,elapsed_ms:Date.now()-start,wall_ms:Date.now()},data||{}));}
Java.perform(function(){
    const prefix='com.gameloft.android.ANMP.GloftMKHM.PushNotification.';
    const C=Java.use(prefix+'C2DMAndroidUtils');
    const Alarm=Java.use('android.app.AlarmManager');
    const alarm=Alarm.set.overload('int','long','android.app.PendingIntent');
    alarm.implementation=function(type,when,pending){event('alarm.set',{type:type,requested_wall_ms:String(when),delay_ms:Number(String(when))-Date.now()});return alarm.call(this,type,when,pending);};
    function shape(bundle){
        if(bundle===null)return null;
        const result={keys:[],numeric:{}};
        const it=bundle.keySet().iterator();
        while(it.hasNext()){const key=String(it.next());result.keys.push(key);}
        if(bundle.containsKey('jrtry'))result.numeric.jrtry=bundle.getInt('jrtry');
        if(bundle.containsKey('jbckff'))result.numeric.jbckff=String(bundle.getLong('jbckff'));
        return result;
    }
    function errors(){const values=[];for(let i=0;i<7;i++)values.push(C.getErrorCode(i));return values;}
    const set=C.SetOfflineDeviceCredential.overload();
    set.implementation=function(){event('SetOfflineDeviceCredential.enter');const result=set.call(this);event('SetOfflineDeviceCredential.return',{result:result});return result;};
    const cb=C.nativeCallBack.overload('int','int','android.os.Bundle');
    cb.implementation=function(request,status,bundle){event('nativeCallBack.enter',{request:request,status:status,bundle:shape(bundle),errors:errors()});const result=cb.call(this,request,status,bundle);event('nativeCallBack.return',{request:request,status:status});return result;};
    const dispatch=C.a.overload('int','int','android.os.Bundle');
    dispatch.implementation=function(request,status,bundle){event('dispatch.enter',{request:request,status:status,bundle:shape(bundle),errors:errors()});const result=dispatch.call(this,request,status,bundle);event('dispatch.return',{request:request,status:status,bundle:shape(bundle)});return result;};
    const token=C.GetJanusToken.overload('java.lang.String','java.lang.String','java.lang.String','int');
    token.implementation=function(a,b,c,request){event('GetJanusToken.enter',{request:request,arguments_redacted:true});const result=token.call(this,a,b,c,request);event('GetJanusToken.return',{request:request,result_empty:result===null||String(result).length===0,errors:errors()});return result;};
    const worker=Java.use(prefix+'g').a.overload('android.os.Bundle');
    worker.implementation=function(bundle){event('credential_worker.enter',{bundle:shape(bundle)});const result=worker.call(this,bundle);event('credential_worker.return',{result:String(result),bundle:shape(bundle)});return result;};
    const receive=C.onReceive.overload('android.content.Context','android.content.Intent');
    receive.implementation=function(context,intent){const action=String(intent.getAction());if(action.endsWith('PN_RETRY_REGITER_ACTION'))event('retry_broadcast',{request:intent.getIntExtra('pn_rqstType',-99),bundle:shape(intent.getBundleExtra('pn_rqstParams'))});return receive.call(this,context,intent);};
    event('observer_ready',{pid:Process.id,java_hooks:7,mutated_returns:false});
});
