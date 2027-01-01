import os, subprocess, json, urllib.request, urllib.error, uuid, datetime
os.environ['CLOUDSDK_CONFIG']=os.path.join(os.environ['LOCALAPPDATA'],'UiTMSapu','gcloud')
proj='project-902f6557-8d22-4197-aa6'
admin=subprocess.check_output(['gcloud.cmd','auth','print-access-token'],text=True).strip()
key=json.load(open('app/google-services.json',encoding='utf8'))['client'][0]['api_key'][0]['current_key']
headers={'Content-Type':'application/json','X-Android-Package':'com.uitmsapu.app','X-Android-Cert':'C49C145A7C31921BAB4B8968047D30531230CBC2','X-Goog-User-Project':proj}
auth='https://identitytoolkit.googleapis.com/v1/'
base=f'https://firestore.googleapis.com/v1/projects/{proj}/databases/(default)/documents'
created=[]; paths=[]
def request(url,data=None,token=None,method='POST'):
 h=dict(headers); h['Authorization']='Bearer '+(token or admin)
 try:
  r=urllib.request.urlopen(urllib.request.Request(url,data=json.dumps(data).encode() if data is not None else None,headers=h,method=method),timeout=30)
  raw=r.read(); return r.status,json.loads(raw) if raw else {}
 except urllib.error.HTTPError as e:
  return e.code,json.loads(e.read().decode())
def fields(**vals):
 def v(x):
  if isinstance(x,bool):return {'booleanValue':x}
  if isinstance(x,int):return {'integerValue':str(x)}
  if isinstance(x,list):return {'arrayValue':{'values':[v(y) for y in x]}}
  return {'stringValue':x}
 return {k:v(x) for k,x in vals.items()}
def expect(code,expected,what,detail):
 if code != expected: raise RuntimeError(f'{what}: HTTP {code}, expected {expected}; {detail.get("error",{}).get("message", "")}')
 print(what+': passed')
try:
 accounts=[]
 for i in range(3):
  email=f'codex-{uuid.uuid4().hex}@student.uitm.edu.my'; password=uuid.uuid4().hex+'Aa1!'
  code,result=request(auth+f'projects/{proj}/accounts?key='+key,{'email':email,'password':password,'emailVerified':True,'displayName':'Test User'})
  expect(code,200,'Create isolated test account',result);uid=result['localId'];created.append(uid)
  code,result=request(auth+'accounts:signInWithPassword?key='+key,{'email':email,'password':password,'returnSecureToken':True},token='')
  expect(code,200,'Sign in verified account',result);accounts.append((uid,result['idToken']))
 owner,driver,other=accounts
 for uid,token in accounts:
  path='users/'+uid;paths.append(path)
  code,res=request(base+'/'+path,{'fields':fields(name='Test User',role='Student',online=True,campus='Tapah',faculty='Computing',vehicle='Test sedan',plate='TST123',vehicleType='car',photo='test')},token,method='PATCH');expect(code,200,'Write own profile',res)
 job='jobs/codex-'+uuid.uuid4().hex;paths.append(job)
 data=fields(type='ride',ownerId=owner[0],ownerCampus='Tapah',ownerName='Test User',pickup='Test pickup',destination='Test destination',item='',quantity=0,passengers=1,fare=500,status='OPEN',driverId='',participants=[owner[0]])
 oldjob='jobs/codex-old-'+uuid.uuid4().hex;paths.append(oldjob)
 oldname=f'projects/{proj}/databases/(default)/documents/{oldjob}'
 olddata=dict(data); olddata.update(fields(ownerId=other[0],participants=[other[0]]))
 oldlock='rideReservations/'+other[0];paths.append(oldlock)
 oldcommit={'writes':[{'update':{'name':oldname,'fields':olddata},'updateTransforms':[{'fieldPath':'createdAt','setToServerValue':'REQUEST_TIME'}]}, {'update':{'name':f'projects/{proj}/databases/(default)/documents/{oldlock}','fields':fields(jobId=oldjob.split('/')[1])}}]}
 code,res=request(base+':commit',oldcommit,other[1]);expect(code,200,'Create legacy address-only job',res)
 incomplete='jobs/codex-incomplete-'+uuid.uuid4().hex
 partial=dict(data);partial['pickupPoint']={'geoPointValue':{'latitude':4.1976,'longitude':101.2627}}
 incompleteName=f'projects/{proj}/databases/(default)/documents/{incomplete}'
 bad={'writes':[{'update':{'name':incompleteName,'fields':partial},'updateTransforms':[{'fieldPath':'createdAt','setToServerValue':'REQUEST_TIME'}]}]}
 code,res=request(base+':commit',bad,owner[1]);expect(code,403,'Reject incomplete coordinates',res)
 data['pickupPoint']={'geoPointValue':{'latitude':4.1976,'longitude':101.2627}}
 data['destinationPoint']={'geoPointValue':{'latitude':4.203,'longitude':101.259}}
 data['scheduledAt']={'timestampValue':(datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(days=1)).isoformat().replace('+00:00','Z')}
 ride_data=dict(data)
 name=f'projects/{proj}/databases/(default)/documents/{job}'
 lock='rideReservations/'+owner[0];paths.append(lock)
 commit={'writes':[{'update':{'name':name,'fields':data},'updateTransforms':[{'fieldPath':'createdAt','setToServerValue':'REQUEST_TIME'}]}, {'update':{'name':f'projects/{proj}/databases/(default)/documents/{lock}','fields':fields(jobId=job.split('/')[1])}}]}
 code,res=request(base+':commit',commit,owner[1]);expect(code,200,'Create shared job',res)
 code,res=request(base+'/'+job,None,driver[1],method='GET');expect(code,200,'Driver reads open job',res)
 assert 'scheduledAt' in res['fields']; print('Future scheduled ride stored: passed')
 assert res['fields']['pickupPoint']['geoPointValue']['latitude']==4.1976
 assert res['fields']['destinationPoint']['geoPointValue']['latitude']==4.203
 print('Driver reads exact pickup and destination coordinates: passed')
 url=base+'/'+job+'?updateMask.fieldPaths=status&updateMask.fieldPaths=driverId&updateMask.fieldPaths=participants&updateMask.fieldPaths=driverName&updateMask.fieldPaths=driverVehicleType'
 data={'fields':fields(status='ACCEPTED',driverId=driver[0],participants=[owner[0],driver[0]],driverName='Test User',driverVehicleType='car')}
 driver_campus_url=base+'/users/'+driver[0]+'?updateMask.fieldPaths=campus'
 code,res=request(driver_campus_url,{'fields':fields(campus='Shah Alam')},driver[1],method='PATCH');expect(code,200,'Temporarily set different driver campus',res)
 code,res=request(url,data,driver[1],method='PATCH');expect(code,403,'Block driver from another campus',res)
 code,res=request(driver_campus_url,{'fields':fields(campus='Tapah')},driver[1],method='PATCH');expect(code,200,'Restore matching driver campus',res)
 code,res=request(url,data,driver[1],method='PATCH');expect(code,200,'Same-campus driver accepts shared job',res)
 code,res=request(base+'/'+job,None,other[1],method='GET');expect(code,403,'Third party denied accepted job',res)
 profileurl='https://asia-southeast1-'+proj+'.cloudfunctions.net/sapu-maps/api/chat/profile'
 def profile(token):
  hdr={'Content-Type':'application/json','X-Firebase-Token':'Bearer '+token}
  try:
   response=urllib.request.urlopen(urllib.request.Request(profileurl,data=json.dumps({'jobId':job.split('/')[1]}).encode(),headers=hdr),timeout=30)
   return response.status,json.load(response)
  except urllib.error.HTTPError as exc:return exc.code,json.loads(exc.read().decode())
 code,res=profile(owner[1]);expect(code,200,'Customer reads driver chat profile',res)
 assert res['name']=='Test User' and res['profileType']=='driver' and res['vehicleType']=='car' and res['vehicle']=='Test sedan' and res['plate']=='TST123' and 'email' not in res
 print('Matched customer sees driver vehicle and registration: passed')
 code,res=profile(driver[1]);expect(code,200,'Driver reads customer chat profile',res)
 assert res['profileType']=='customer' and res['name']=='Test User' and 'vehicleType' not in res and 'plate' not in res and 'campus' not in res
 print('Matched driver sees customer name and profile photo only: passed')
 code,res=profile(other[1]);expect(code,403,'Third party denied chat profile',res)

 msg=job+'/messages/codex';paths.append(msg)
 name=f'projects/{proj}/databases/(default)/documents/{msg}'
 commit={'writes':[{'update':{'name':name,'fields':fields(senderId=driver[0],body='test')},'updateTransforms':[{'fieldPath':'createdAt','setToServerValue':'REQUEST_TIME'}]}]}
 code,res=request(base+':commit',commit,driver[1]);expect(code,200,'Driver sends chat message',res)
 code,res=request(base+'/'+msg,None,owner[1],method='GET');expect(code,200,'Customer reads chat message',res)
 code,res=request(base+'/'+msg,None,other[1],method='GET');expect(code,403,'Third party denied chat',res)

 duplicate='jobs/codex-duplicate-'+uuid.uuid4().hex
 duplicate_name=f'projects/{proj}/databases/(default)/documents/{duplicate}'
 repeat={'writes':[{'update':{'name':duplicate_name,'fields':ride_data},'updateTransforms':[{'fieldPath':'createdAt','setToServerValue':'REQUEST_TIME'}]}, {'update':{'name':f'projects/{proj}/databases/(default)/documents/{lock}','fields':fields(jobId=duplicate.split('/')[1])}}]}
 code,res=request(base+':commit',repeat,owner[1]);expect(code,403,'Block second unfinished ride',res)
 statusurl=base+'/'+job+'?updateMask.fieldPaths=status'
 def status(actor, value, expected):
  if value in ('COMPLETED','CANCELLED'):
   write={'update':{'name':f'projects/{proj}/databases/(default)/documents/{job}','fields':fields(status=value)},
          'updateMask':{'fieldPaths':['status']},'updateTransforms':[{'fieldPath':'closedAt','setToServerValue':'REQUEST_TIME'}]}
   code,res=request(base+':commit',{'writes':[write]},actor[1])
  else:
   code,res=request(statusurl,{'fields':fields(status=value)},actor[1],method='PATCH')
  expect(code,expected,'Trip status '+value,res)
 status(other,'EN_ROUTE',403);status(driver,'EN_ROUTE',200)
 code,res=profile(owner[1]);expect(code,200,'Customer reads profile during trip',res)
 tracking=job+'/tracking/current';paths.append(tracking)
 tracking_name=f'projects/{proj}/databases/(default)/documents/{tracking}'
 track={'writes':[{'update':{'name':tracking_name,'fields':{'point':{'geoPointValue':{'latitude':4.2,'longitude':101.2}}}},'updateTransforms':[{'fieldPath':'updatedAt','setToServerValue':'REQUEST_TIME'}]}]}
 code,res=request(base+':commit',track,driver[1]);expect(code,200,'Driver shares active location',res)
 code,res=request(base+'/'+tracking,None,owner[1],method='GET');expect(code,200,'Customer reads active location',res)
 code,res=request(base+'/'+tracking,None,other[1],method='GET');expect(code,403,'Outsider denied location',res)
 status(driver,'COMPLETED',403);status(driver,'ARRIVED_PICKUP',200);status(driver,'PICKED_UP',200);status(driver,'ARRIVED_DESTINATION',200)
 complete={'writes':[{'update':{'name':f'projects/{proj}/databases/(default)/documents/{job}','fields':fields(status='COMPLETED')},'updateMask':{'fieldPaths':['status']},'updateTransforms':[{'fieldPath':'closedAt','setToServerValue':'REQUEST_TIME'}]},{'delete':tracking_name}]}
 code,res=request(base+':commit',complete,driver[1]);expect(code,200,'Complete and erase current location',res)
 code,res=request(base+'/'+tracking,None,owner[1],method='GET');expect(code,403,'Location denied after completion',res)
 code,res=request(base+':commit',repeat,owner[1]);expect(code,200,'Allow next ride after completion',res);paths.append(duplicate)
 bike='jobs/codex-bike-'+uuid.uuid4().hex;paths.append(bike);bikeitem=bike+'/items/item_0';paths.append(bikeitem)
 bikefields=fields(type='shopper',requiredVehicle='motorcycle',ownerId=owner[0],ownerCampus='Tapah',ownerName='Test User',pickup='Test shop',destination='Test delivery',item='Test item × 2',quantity=2,itemCount=1,itemsTotalSen=-1,passengers=0,fare=400,status='OPEN',driverId='',participants=[owner[0]])
 bikename=f'projects/{proj}/databases/(default)/documents/{bike}'
 bikeitemname=f'projects/{proj}/databases/(default)/documents/{bikeitem}'
 bikecommit={'writes':[{'update':{'name':bikename,'fields':bikefields},'updateTransforms':[{'fieldPath':'createdAt','setToServerValue':'REQUEST_TIME'}]},
                       {'update':{'name':bikeitemname,'fields':fields(name='Test item',quantity=2,position=0)}}]}
 code,res=request(base+':commit',bikecommit,owner[1]);expect(code,200,'Create motorcycle shopper job',res)
 code,res=request(base+'/'+bikeitem,None,owner[1],method='GET');expect(code,200,'Customer reads shopper item list',res)
 accepturl=base+'/'+bike+'?updateMask.fieldPaths=status&updateMask.fieldPaths=driverId&updateMask.fieldPaths=participants&updateMask.fieldPaths=driverName&updateMask.fieldPaths=driverVehicleType'
 accepted={'fields':fields(status='ACCEPTED',driverId=driver[0],participants=[owner[0],driver[0]],driverName='Test User',driverVehicleType='car')}
 code,res=request(accepturl,accepted,driver[1],method='PATCH');expect(code,403,'Car cannot accept motorcycle offer',res)
 driverurl=base+'/users/'+driver[0]+'?updateMask.fieldPaths=vehicleType'
 code,res=request(driverurl,{'fields':fields(vehicleType='motorcycle')},driver[1],method='PATCH');expect(code,200,'Set motorcycle driver',res)
 oldurl=base+'/'+oldjob+'?updateMask.fieldPaths=status&updateMask.fieldPaths=driverId&updateMask.fieldPaths=participants'
 code,res=request(oldurl,accepted,driver[1],method='PATCH');expect(code,403,'Motorcycle cannot accept ride',res)
 bikeaccepted={'fields':fields(status='ACCEPTED',driverId=driver[0],participants=[owner[0],driver[0]],driverName='Test User',driverVehicleType='motorcycle')}
 code,res=request(accepturl,bikeaccepted,driver[1],method='PATCH');expect(code,200,'Motorcycle accepts shopper job',res)
 totalurl=base+'/'+bike+'?updateMask.fieldPaths=itemsTotalSen'
 code,res=request(totalurl,{'fields':fields(itemsTotalSen=1750)},driver[1],method='PATCH');expect(code,200,'Assigned driver sets combined item total',res)
 code,res=request(base+'/'+bike,None,owner[1],method='GET');expect(code,200,'Customer sees item total',res)
 assert int(res['fields']['itemsTotalSen']['integerValue'])==1750;print('Customer sees combined item cost separate from driver fee: passed')
 code,res=request(totalurl,{'fields':fields(itemsTotalSen=2000)},owner[1],method='PATCH');expect(code,403,'Customer cannot set driver item total',res)

finally:
 for path in reversed(paths):
  code,res=request(base+'/'+path,None,admin,method='DELETE')
  if code not in (200,404): print('Cleanup document failed:',path,code)
 for uid in created:
  code,res=request(auth+f'projects/{proj}/accounts:delete',{'localId':uid})
  if code != 200: print('Cleanup account failed:',uid,code)
 print('Test cleanup completed')
