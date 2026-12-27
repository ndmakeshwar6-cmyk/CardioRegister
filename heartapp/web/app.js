const $=s=>document.querySelector(s), app=$('#app');
const L={age:'Age',sex:'Sex',cp:'Chest pain type',exang:'Exercise chest pain',trestbps:'Blood pressure',chol:'Cholesterol',fbs:'Fasting sugar',thalach:'Max heart rate',restecg:'Resting ECG',oldpeak:'ST depression',slope:'ST slope',ca:'Major vessels',thal:'Thallium test'};
const esc=s=>s.replace(/[&<>"']/g,c=>'&#'+c.charCodeAt(0)+';');
const post=(u,b)=>fetch(u,{method:'POST',body:b&&new URLSearchParams(b)});
const parse=l=>{const [t,name,score,inputs,f]=l.split('\t');return{t,name,score:+score,inputs:new URLSearchParams(inputs),f:(f||'').split(',').filter(Boolean).map(x=>x.split(':'))}};
const records=async()=>(await(await post('/records')).text()).split('\n').filter(Boolean).map(parse).reverse();
const table=r=>r.length?`<table><tr><th>Patient</th><th>Date</th><th>Score</th><th></th></tr>${r.map(p=>`<tr><td>${esc(p.name)}</td><td>${new Date(+p.t).toLocaleString()}</td><td class="${p.score>=70?'hi':''}">${p.score}%</td><td><a href="#report/${p.t}">Open report</a></td></tr>`).join('')}</table>`:'<p>No assessments yet. <a href="#new">Start the first one.</a></p>';

const pulse=$('#home .line').outerHTML;
const hero=(title,sub)=>`<section class="hero"><div><h1>${title}</h1><p>${sub}</p></div><img class="heart" src="/heart.png" alt=""></section>${pulse}`;
const stat=(n,t,hi)=>`<div class="panel stat"><div class="big ${hi?'hi':''}">${n}</div>${t}<svg viewBox="0 0 200 60" aria-hidden="true"><path class="ecg" d="M0 40h60l8-8 8 8h20l8 8 12-44 12 48 8-12h64"/></svg></div>`;
async function show(){
  const me=await(await post('/me')).text(), out=me[0]==='?';
  $('#home').hidden=!out; app.hidden=out; $('header').hidden=out;
  if(out){$('#mode').textContent=me==='?setup'?'Create your staff account':'Sign in';return}
  const [page,id]=location.hash.slice(1).split('/');
  document.querySelectorAll('nav a').forEach(a=>a.classList.toggle('on',a.hash==='#'+(page==='report'?'patients':page||'dash')));
  if(page==='new') return wizard();
  if(page==='model'){
    const t=await(await post('/model')).text();
    const cards=t.split('\n\n').slice(1,3).map(x=>{const [name,...rest]=x.split('\n');const acc=(x.match(/accuracy ([\d.]+%)/)||[])[1];return stat(acc||'',`<h2>${name}</h2><pre>${rest.join('\n')}</pre>`)}).join('');
    app.innerHTML=hero('How far to <i>trust it.</i>','Tested with 10-fold cross-validation on 297 patients.')+`<div class="row">${cards}</div><p>${t.split('\n').pop()}. Data: UCI Heart Disease, Cleveland (CC BY 4.0). Small, old and not validated for clinical use.</p>`;return}
  const all=await records();
  if(page==='report'){
    const p=all.find(r=>r.t===id); if(!p) return location.hash='dash';
    const f=p.f.sort((a,b)=>Math.abs(b[1])-Math.abs(a[1])).slice(0,5);
    const past=all.filter(r=>r.name===p.name);
    app.innerHTML=hero(`<i>${esc(p.name)}</i>`,'Assessment report')+`<div class="panel"><div class="big ${p.score>=70?'hi':''}">${p.score}%</div><p>Model score, ${new Date(+p.t).toLocaleString()}</p><h2>What moved the score</h2><p>Each input compared with a typical value, in points.</p><table>${f.map(([n,v])=>`<tr><td>${L[n]}</td><td style="width:50%"><div class="bar" style="width:${Math.min(100,Math.abs(v)*3)}%;${v>0?'background:var(--rose)':''}"></div></td><td>${v>0?'+':''}${v}</td></tr>`).join('')}</table><h2>Recorded inputs</h2><p>${[...p.inputs].map(([k,v])=>`${L[k]}: ${esc(v)}`).join(' · ')}</p><p>Category inputs are shown as dataset codes. Decision support only, not a diagnosis.</p></div>${past.length>1?`<h2>History</h2>${table(past)}`:''}<button onclick="print()">Print or save as PDF</button>`;return}
  if(page==='patients'){app.innerHTML=hero('Every heart, <i>on record.</i>','Search past assessments by name or ID.')+'<p><input id="q" placeholder="Search by name or ID" aria-label="Search"></p><div id="list"></div>';const draw=()=>$('#list').innerHTML=table(all.filter(r=>r.name.toLowerCase().includes($('#q').value.toLowerCase())));$('#q').oninput=draw;return draw()}
  const nice=me.replace(/@?(gmail|yahoo|outlook)\.com$/i,'');
  app.innerHTML=hero(`Welcome, <i>${esc(nice)}.</i>`,'Today’s view of the hearts in your care.')+`<div class="row">${stat(all.length,'assessments saved')}${stat(all.filter(r=>r.score>=70).length,'scored 70% or higher',true)}</div><p><a href="#new">Start a new assessment ↗</a></p><h2>Recent</h2>${table(all.slice(0,8))}`;
}
function wizard(){
  app.innerHTML=$('#newT').innerHTML;
  app.querySelector('h1').outerHTML=hero('A new <i>assessment.</i>','Three short steps.')+'<div class="steps"><span>1. About the patient</span><span>2. Vitals and blood</span><span>3. Heart tests</span></div>';
  const form=$('#assess'), steps=[...form.querySelectorAll('fieldset')]; let i=0;
  const draw=()=>{app.querySelectorAll('.steps span').forEach((s,k)=>s.classList.toggle('on',k<=i));steps.forEach((s,k)=>s.hidden=k!==i);$('#back').hidden=!i;$('#next').hidden=i===steps.length-1;$('#run').hidden=i!==steps.length-1};
  const valid=()=>[...steps[i].querySelectorAll('input,select'),form.elements.patient].every(e=>e.reportValidity());
  $('#next').onclick=()=>{if(valid()){i++;draw()}};
  $('#back').onclick=()=>{i--;draw()};
  form.onsubmit=async e=>{e.preventDefault();if(i<steps.length-1)return $('#next').click();if(!valid())return;
    const r=await post('/predict',new FormData(form)), t=await r.text();
    if(r.ok) location.hash='report/'+t.split('\t')[0]; else $('#msg').textContent=t};
  draw();
}
$('#login').onsubmit=async e=>{e.preventDefault();const r=await post('/login',new FormData(e.target));$('#err').textContent=r.ok?'':await r.text();if(r.ok){e.target.reset();location.hash='dash';show()}};
$('#bye').onclick=async()=>{await post('/logout');location.hash='';show()};
onhashchange=()=>{scrollTo(0,0);show()}; show();
