const functions = require('@google-cloud/functions-framework');
const admin = require('firebase-admin');
admin.initializeApp();
const db = admin.firestore();
function decode(s) {
  let i=0,lat=0,lng=0,points=[];
  while(i<s.length) {
    const read=()=>{let n=0,shift=0,b;do{if(i>=s.length||shift>30)throw Error('Invalid route');b=s.charCodeAt(i++)-63;n|=(b&31)<<shift;shift+=5;}while(b>=32);return n&1?~(n>>1):n>>1;};
    lat+=read();lng+=read();points.push([lng/1e5,lat/1e5]);
  } return points;
}
functions.http('maps', async (req,res) => {
  res.set('Cache-Control','no-store');
  try {
    const match = /^Bearer (.+)$/.exec(req.get('X-Firebase-Token')||'');
    if (!match) return res.status(401).json({error:'Sign in required'});
    const user = await admin.auth().verifyIdToken(match[1], true);
    if (!user.email_verified || !/^[^@\s]+@student\.uitm\.edu\.my$/i.test(user.email||'')) return res.status(403).json({error:'Student account required'});
    const ref=db.collection('mapLimits').doc(user.uid), minute=Math.floor(Date.now()/60000);
    await db.runTransaction(async tx=>{const snap=await tx.get(ref),value=snap.data()||{},count=value.minute===minute?(value.count||0):0;if(count>=20)throw Error('RATE_LIMIT');tx.set(ref,{minute,count:count+1});});
    if (req.method === 'POST' && req.path === '/api/chat/profile') {
      const jobId = req.body && req.body.jobId;
      if (typeof jobId !== 'string' || !/^[a-zA-Z0-9_-]{1,128}$/.test(jobId)) return res.status(400).json({error:'Invalid job'});
      const job = await db.collection('jobs').doc(jobId).get();
      if (!job.exists || !['ACCEPTED', 'EN_ROUTE', 'ARRIVED_PICKUP', 'PICKED_UP', 'ARRIVED_DESTINATION', 'COMPLETED'].includes(job.get('status')) || !(job.get('participants') || []).includes(user.uid))
        return res.status(403).json({error:'Not a participant'});
      const other = user.uid === job.get('ownerId') ? job.get('driverId') : job.get('ownerId');
      if (!other || !(job.get('participants') || []).includes(other)) return res.status(404).json({error:'Profile unavailable'});
      const profile = await db.collection('users').doc(other).get();
      if (!profile.exists) return res.status(404).json({error:'Profile unavailable'});
      const isDriver = other === job.get('driverId');
      const result = {name:profile.get('name') || '', profileType:isDriver ? 'driver' : 'customer', photo:profile.get('photo') || ''};
      if (isDriver) Object.assign(result, {campus:profile.get('campus') || '', faculty:profile.get('faculty') || '',
        vehicleType:profile.get('vehicleType') || 'car', vehicle:profile.get('vehicle') || '', plate:profile.get('plate') || ''});
      return res.json(result);
    }
    let url,payload,mask,kind;
    if(req.method==='POST' && req.path==='/api/map/route') {
      const c=req.body && req.body.coordinates;
      if(!Array.isArray(c)||c.length!==2||c.some(p=>!Array.isArray(p)||p.length!==2||!p.every(Number.isFinite)||p[0]<99||p[0]>120||p[1]<0.5||p[1]>8)) return res.status(400).json({error:'Invalid locations'});
      const waypoint=p=>({location:{latLng:{latitude:p[1],longitude:p[0]}}});
      url='https://routes.googleapis.com/directions/v2:computeRoutes';payload={origin:waypoint(c[0]),destination:waypoint(c[1]),travelMode:'DRIVE',routingPreference:'TRAFFIC_AWARE'};mask='routes.distanceMeters,routes.duration,routes.polyline.encodedPolyline';kind='route';
    } else if(req.method==='GET' && req.path==='/api/map/search') {
      const q=req.query.q;
      if(typeof q!=='string'||q.trim().length<1||q.length>160)return res.status(400).json({error:'Invalid search'});
      url='https://places.googleapis.com/v1/places:searchText';payload={textQuery:q.trim(),maxResultCount:8,regionCode:'MY'};mask='places.displayName,places.formattedAddress,places.location';kind='search';
    } else return res.status(404).json({error:'Not found'});
    const google=await fetch(url,{method:'POST',headers:{'Content-Type':'application/json','X-Goog-Api-Key':process.env.MAPS_KEY.trim(),'X-Goog-FieldMask':mask},body:JSON.stringify(payload),signal:AbortSignal.timeout(15000)});
    if(!google.ok) return res.status(502).json({error:'Map provider unavailable'});
    const data=await google.json();
    if(kind==='search') return res.json({features:(data.places||[]).filter(p=>p.location).map(p=>({geometry:{coordinates:[p.location.longitude,p.location.latitude]},properties:{label:[p.displayName?.text,p.formattedAddress].filter(Boolean).join(', ')}}))});
    const route=data.routes?.[0];if(!route)return res.status(404).json({error:'Route unavailable'});
    const coordinates=decode(route.polyline.encodedPolyline);return res.json({features:[{properties:{summary:{distance:route.distanceMeters,duration:parseFloat(route.duration)}},geometry:{coordinates}}]});
  } catch(e) { if(e.message==='RATE_LIMIT')return res.status(429).json({error:'Too many requests'});console.error('Maps request failed',e.code||e.message);return res.status(500).json({error:'Map request unavailable'}); }
});
