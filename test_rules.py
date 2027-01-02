import json, os, subprocess, urllib.request
os.environ['CLOUDSDK_CONFIG']=os.path.join(os.environ['LOCALAPPDATA'],'UiTMSapu','gcloud')
token=subprocess.check_output(['gcloud.cmd','auth','print-access-token'],text=True).strip()
source=open('firestore.rules',encoding='utf-8-sig').read()
base='/databases/(default)/documents/'
def case(path, method, uid, verified, expected, resource=None, mocks=None):
    req={'path':base+path,'method':method}
    if uid: req['auth']={'uid':uid,'token':{'email_verified':verified,'email':uid+'@student.uitm.edu.my'}}
    t={'expectation':expected,'request':req}
    if resource is not None:t['resource']={'data':resource}
    if mocks is not None:t['functionMocks']=mocks
    return t
job={'ownerId':'owner','driverId':'driver','participants':['owner','driver'],'status':'ACCEPTED'}
parent=[{'function':'get','args':[{'exact_value':base+'jobs/j1'}],'result':{'value':{'data':job}}}]
tests=[case('users/owner','get','owner',True,'ALLOW'),case('users/owner','get','other',True,'DENY'),case('users/owner','get',None,False,'DENY'),case('jobs/j1','get','stranger',True,'DENY',job),case('jobs/j1','get','driver',True,'ALLOW',job),case('jobs/j1','get','stranger',True,'ALLOW',{'status':'OPEN','participants':['owner']}),case('jobs/j1/messages/m1','get','driver',True,'ALLOW',mocks=parent),case('jobs/j1/messages/m1','get','other',True,'DENY',mocks=parent),case('jobs/j1/messages/m1','get','driver',False,'DENY',mocks=parent)]
driver_docs=[{'function':'exists','args':[{'exact_value':base+'users/driver/private/driver'}],'result':{'value':True}},
             {'function':'get','args':[{'exact_value':base+'users/driver/private/driver'}],'result':{'value':{'data':{'licenseNumber':'L1','licenseExpiry':{'timestampValue':'2099-01-01T00:00:00Z'},'stickerPhoto':'photo'}}}}]
online=[{'function':'get','args':[{'exact_value':base+'users/driver'}],'result':{'value':{'data':{'online':True,'campus':'Tapah','faculty':'Computing','vehicle':'Car','plate':'ABC123','photo':'photo'}}}}] + driver_docs
owner_tapah=[{'function':'get','args':[{'exact_value':base+'users/owner'}],'result':{'value':{'data':{'campus':'Tapah'}}}}]
owner_shah_alam=[{'function':'get','args':[{'exact_value':base+'users/owner'}],'result':{'value':{'data':{'campus':'Shah Alam'}}}}]
owner_missing_campus=[{'function':'get','args':[{'exact_value':base+'users/owner'}],'result':{'value':{'data':{'name':'Owner'}}}}]
same_campus=online+owner_tapah
different_campus=online+owner_shah_alam
driver_shah_alam=[{'function':'get','args':[{'exact_value':base+'users/driver'}],'result':{'value':{'data':{'online':True,'campus':'Shah Alam','faculty':'Computing','vehicle':'Car','plate':'ABC123','photo':'photo'}}}}]
offline=[{'function':'get','args':[{'exact_value':base+'users/driver'}],'result':{'value':{'data':{'online':False}}}}]
old={'type':'ride','ownerId':'owner','driverId':'','participants':['owner'],'status':'OPEN'}
new={'type':'ride','ownerId':'owner','driverId':'driver','participants':['owner','driver'],'status':'ACCEPTED'}
def update(uid, before, after, mocks, expectation):
    t=case('jobs/j1','update',uid,True,expectation,before,mocks)
    t['request']['time']='2027-01-01T00:00:00Z'
    t['request']['resource']={'data':after}
    return t
tests += [update('driver',old,new,same_campus,'ALLOW'),update('driver',old,new,offline,'DENY'),
          update('driver',old,new,different_campus,'DENY'),update('driver',old,new,driver_shah_alam+owner_tapah,'DENY'),
          update('driver',old,new,online+owner_missing_campus,'DENY'),
          update('driver',dict(old,status='ACCEPTED',driverId='other'),new,online,'DENY'),
          update('driver',old,dict(new,ownerId='driver'),online,'DENY')]
motor=[{'function':'get','args':[{'exact_value':base+'users/driver'}],'result':{'value':{'data':{'name':'Driver','online':True,'campus':'Tapah','faculty':'Computing','vehicle':'Bike','plate':'ABC123','photo':'photo','vehicleType':'motorcycle'}}}}] + driver_docs
bike_old=dict(old,type='shopper',requiredVehicle='motorcycle');bike_new=dict(new,type='shopper',requiredVehicle='motorcycle')
tests += [update('driver',old,new,motor,'DENY'),update('driver',bike_old,bike_new,motor+owner_tapah,'ALLOW'),update('driver',bike_old,bike_new,online,'DENY')]
motorized_accept=dict(bike_new,driverName='Driver',driverVehicleType='motorcycle')
tests += [update('driver',bike_old,motorized_accept,online,'DENY'),update('driver',bike_old,motorized_accept,motor+owner_tapah,'ALLOW')]
nonstudent=case('jobs/j1','get','outside',True,'DENY',{'status':'OPEN','participants':['owner']})
nonstudent['request']['auth']['token']['email']='outside@example.com'
tests.append(nonstudent)
tests.append(update('driver',old,new,[{'function':'get','args':[{'exact_value':base+'users/driver'}],'result':{'value':{'data':{'online':True}}}}],'DENY'))
active=dict(job,status='EN_ROUTE')
activeparent=[{'function':'get','args':[{'exact_value':base+'jobs/j1'}],'result':{'value':{'data':active}}}]
tests += [case('jobs/j1/messages/m1','get','driver',True,'ALLOW',mocks=activeparent),
          case('jobs/j1/tracking/current','get','owner',True,'ALLOW',mocks=activeparent),
          case('jobs/j1/tracking/current','get','other',True,'DENY',mocks=activeparent),
          case('jobs/j1/tracking/current','get','owner',True,'DENY',mocks=parent),
          update('driver',job,active,online,'ALLOW'),
          update('owner',job,active,online,'DENY'),
          update('driver',job,dict(job,status='COMPLETED'),online,'DENY'),
          update('owner',job,dict(job,status='CANCELLED'),online,'ALLOW'),
          update('driver',active,dict(active,status='CANCELLED'),online,'DENY')]
cancelled=dict(job,status='CANCELLED')
cancelled_parent=[{'function':'get','args':[{'exact_value':base+'jobs/j1'}],'result':{'value':{'data':cancelled}}}]
tests.append(case('jobs/j1/messages/m2','get','driver',True,'ALLOW',mocks=cancelled_parent))
cancelled_create=case('jobs/j1/messages/m2','create','driver',True,'DENY',mocks=cancelled_parent)
cancelled_create['request']['time']='2026-12-08T00:00:00Z'
cancelled_create['request']['resource']={'data':{'senderId':'driver','body':'closed chat','createdAt':{'timestampValue':'2026-12-08T00:00:00Z'}}}
tests.append(cancelled_create)
shopper_open={'type':'shopper','ownerId':'owner','driverId':'','participants':['owner'],'status':'OPEN','item':'Tea × 2, Bread × 1','quantity':3,'itemCount':2,'itemsTotalSen':-1}
shopper_parent=[{'function':'exists','args':[{'exact_value':base+'jobs/shop'}],'result':{'value':True}},
                {'function':'get','args':[{'exact_value':base+'jobs/shop'}],'result':{'value':{'data':shopper_open}}}]
tests += [case('jobs/shop/items/item_0','get','stranger',True,'ALLOW',mocks=shopper_parent),
          case('jobs/shop/items/item_0','get','stranger',True,'DENY',mocks=[{'function':'exists','args':[{'exact_value':base+'jobs/shop'}],'result':{'value':True}},
              {'function':'get','args':[{'exact_value':base+'jobs/shop'}],'result':{'value':{'data':dict(shopper_open,status='ACCEPTED',driverId='driver',participants=['owner','driver'])}}}])]
new_shop=dict(shopper_open,ownerId='owner',ownerName='Owner',pickup='Shop',destination='Hostel',passengers=0,fare=500,driverId='',participants=['owner'],requiredVehicle='car')
item_path='jobs/newshop/items/item_0'
item_data={'name':'Tea','quantity':2,'position':0,'purchased':False}
item_mocks=[{'function':'exists','args':[{'exact_value':base+'jobs/newshop'}],'result':{'value':False}},
            {'function':'getAfter','args':[{'exact_value':base+'jobs/newshop'}],'result':{'value':{'data':new_shop}}}]
item_create=case(item_path,'create','owner',True,'ALLOW',mocks=item_mocks); item_create['request']['resource']={'data':item_data}
item_bad=case(item_path,'create','owner',True,'DENY',mocks=item_mocks); item_bad['request']['resource']={'data':dict(item_data,quantity=0)}
item_prechecked=case(item_path,'create','owner',True,'DENY',mocks=item_mocks); item_prechecked['request']['resource']={'data':dict(item_data,purchased=True)}
late_item_mocks=[{'function':'exists','args':[{'exact_value':base+'jobs/newshop'}],'result':{'value':True}},
                 {'function':'getAfter','args':[{'exact_value':base+'jobs/newshop'}],'result':{'value':{'data':new_shop}}}]
late_item=case('jobs/newshop/items/item_1','create','owner',True,'DENY',mocks=late_item_mocks); late_item['request']['resource']={'data':dict(item_data,position=1)}
tests += [item_create,item_bad,item_prechecked,late_item]
shopper_accepted=dict(shopper_open,status='ACCEPTED',driverId='driver',participants=['owner','driver'])
priced=dict(shopper_accepted,itemsTotalSen=1250)
tests += [update('driver',shopper_accepted,priced,[],'ALLOW'),
          update('owner',shopper_accepted,priced,[],'DENY'),
          update('driver',shopper_accepted,dict(priced,item='Changed'),[],'DENY'),
          update('driver',dict(shopper_accepted,status='COMPLETED'),dict(shopper_accepted,status='COMPLETED',itemsTotalSen=1250),[],'DENY'),
          update('driver',shopper_open,dict(shopper_open,itemsTotalSen=1250),[],'DENY')]
item_before={'name':'Tea','quantity':2,'position':0,'purchased':False}
item_bought=dict(item_before,purchased=True)
def item_update(uid, job_data, after, expected):
    mocks=[{'function':'get','args':[{'exact_value':base+'jobs/j1'}],'result':{'value':{'data':job_data}}}]
    t=case('jobs/j1/items/item_0','update',uid,True,expected,item_before,mocks=mocks)
    t['request']['resource']={'data':after}
    return t
tests += [item_update('driver',shopper_accepted,item_bought,'ALLOW'),
          item_update('owner',shopper_accepted,item_bought,'DENY'),
          item_update('driver',dict(shopper_accepted,status='COMPLETED'),item_bought,'DENY'),
          item_update('driver',dict(shopper_accepted,type='ride'),item_bought,'DENY'),
          item_update('driver',shopper_accepted,dict(item_bought,name='Changed'),'DENY'),
          item_update('driver',shopper_accepted,dict(item_before,purchased='yes'),'DENY')]
futurejob={'ownerId':'owner','type':'ride','status':'OPEN'}
after=[{'function':'getAfter','args':[{'exact_value':base+'jobs/new'}],'result':{'value':{'data':futurejob}}},
       {'function':'exists','args':[{'exact_value':base+'rideReservations/owner'}],'result':{'value':False}}]
reservation=case('rideReservations/owner','create','owner',True,'ALLOW',mocks=after)
reservation['request']['resource']={'data':{'jobId':'new'}}
tests.append(reservation)
tests.append(case('rideReservations/owner','get','other',True,'DENY'))
def reservation_update(previous_status, legacy_status, expected):
    mocks=[{'function':'getAfter','args':[{'exact_value':base+'jobs/new'}],'result':{'value':{'data':futurejob}}},
           {'function':'exists','args':[{'exact_value':base+'rideReservations/owner'}],'result':{'value':True}},
           {'function':'exists','args':[{'exact_value':base+'jobs/old'}],'result':{'value':True}},
           {'function':'get','args':[{'exact_value':base+'jobs/old'}],'result':{'value':{'data':{'status':previous_status}}}},
           {'function':'exists','args':[{'exact_value':base+'jobs/legacy'}],'result':{'value':True}},
           {'function':'get','args':[{'exact_value':base+'jobs/legacy'}],'result':{'value':{'data':{'status':legacy_status}}}}]
    t=case('rideReservations/owner','update','owner',True,expected,{'jobId':'old','legacyJobId':'legacy'},mocks)
    t['request']['resource']={'data':{'jobId':'new'}}
    return t
tests += [reservation_update('COMPLETED','CANCELLED','ALLOW'), reservation_update('OPEN','CANCELLED','DENY'), reservation_update('COMPLETED','ACCEPTED','DENY')]
wallet_data={'balanceSen':5000,'heldSen':0,'updatedAt':{'timestampValue':'2026-12-08T00:00:00Z'}}
tests += [case('wallets/owner','get','owner',True,'ALLOW',wallet_data),
          case('wallets/owner','get','other',True,'DENY',wallet_data),
          case('wallets/owner','update','owner',True,'DENY',wallet_data),
          case('wallets/owner/transactions/t1','get','owner',True,'ALLOW',{'type':'TOP_UP','amountSen':500}),
          case('wallets/owner/transactions/t1','get','other',True,'DENY',{'type':'TOP_UP','amountSen':500})]
wallet_create=case('wallets/owner/transactions/t2','create','owner',True,'DENY')
wallet_create['request']['resource']={'data':{'type':'TOP_UP','amountSen':500,'ownerId':'owner','simulation':True}}
tests.append(wallet_create)
wallet_job=dict(old,paymentMethod='WALLET',walletHeldSen=0,walletStatus='PENDING',ownerCampus='Tapah',requiredVehicle='car')
wallet_accepted=dict(wallet_job,status='ACCEPTED',driverId='driver',participants=['owner','driver'])
tests.append(update('driver',wallet_job,wallet_accepted,same_campus,'DENY'))
wallet_active=dict(wallet_accepted,status='EN_ROUTE')
tests.append(update('driver',wallet_accepted,wallet_active,[],'ALLOW'))
tests.append(update('owner',wallet_accepted,dict(wallet_accepted,status='CANCELLED'),[],'DENY'))
wallet_shop=dict(shopper_accepted,paymentMethod='WALLET',walletHeldSen=500,walletStatus='HELD')
tests.append(update('driver',wallet_shop,dict(wallet_shop,itemsTotalSen=2000,walletHeldSen=2000),[],'DENY'))
proof_job=dict(shopper_accepted,status='COMPLETED')
def proof_parent(data):
    return [{'function':'get','args':[{'exact_value':base+'jobs/shop'}],'result':{'value':{'data':data}}}]
tests += [case('driverRatings/driver','get','owner',True,'ALLOW',{'sum':9,'count':2}),
          case('driverRatings/driver','update','driver',True,'DENY',{'sum':9,'count':2}),
          case('reports/owner_shop','get','owner',True,'DENY',{'reason':'Problem'}),
          case('reports/owner_shop','create','owner',True,'DENY'),
          case('jobs/shop/proof/delivery','get','owner',True,'ALLOW',mocks=proof_parent(proof_job)),
          case('jobs/shop/proof/delivery','get','driver',True,'ALLOW',mocks=proof_parent(proof_job)),
          case('jobs/shop/proof/delivery','get','other',True,'DENY',mocks=proof_parent(proof_job)),
          case('jobs/shop/proof/delivery','get','owner',True,'DENY',mocks=proof_parent(shopper_accepted)),
          case('jobs/shop/proof/delivery','get','owner',True,'DENY',mocks=proof_parent(dict(proof_job,type='ride'))),
          case('jobs/shop/proof/delivery','create','driver',True,'DENY',mocks=proof_parent(proof_job))]
# The Rules test API mock encodes nested timestamps as maps. Positive driver
# acceptance cases use real Firestore timestamps in tests/firestore_emulator.cjs.
driver_allow = [t for t in tests if t.get('expectation') == 'ALLOW'
                and t['request']['path'] == base + 'jobs/j1' and t['request']['method'] == 'update'
                and any(m.get('function') == 'exists' and m.get('args', [{}])[0].get('exact_value') == base + 'users/driver/private/driver'
                        for m in t.get('functionMocks', []))]
tests = [t for t in tests if t not in driver_allow]
print('Driver acceptance with real timestamps has separate emulator coverage;', len(driver_allow), 'mock cases excluded')
body=json.dumps({'source' :{'files':[{'name':'firestore.rules','content':source}]},'testSuite':{'testCases':tests}}).encode()
r=urllib.request.Request('https://firebaserules.googleapis.com/v1/projects/project-902f6557-8d22-4197-aa6:test',data=body,headers={'Authorization':'Bearer '+token,'X-Goog-User-Project':'project-902f6557-8d22-4197-aa6','Content-Type':'application/json'})
try:
 result=json.load(urllib.request.urlopen(r)); bad=[(i,x,tests[i]) for i,x in enumerate(result.get('testResults',[])) if x.get('state')!='SUCCESS']; print('Rules tests:',len(result.get('testResults',[])),'passed; failures:',json.dumps(bad));
 if not result.get('testResults'): print('Rules test API response:',json.dumps(result))
 assert all(x.get('state')=='SUCCESS' for x in result.get('testResults',[])) and len(result.get('testResults',[]))==len(tests)
except urllib.error.HTTPError as e: print(e.read().decode()); raise
