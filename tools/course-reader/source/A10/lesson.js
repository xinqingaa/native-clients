// A single data source for the vector grid, the attention scores and the worked example.
const tokens=[...'我爱北京的秋天'];
const keys=[[0,1],[1,1],[2,0],[0,2],[1,0],[1,2],[2,1]];
const vals=[[1,0],[0,1],[2,1],[1,2],[1,1],[0,2],[2,0]];
const query=[[1,0],[0,1],[1,1],[1,0],[0,1],[1,1],[1,0]];
function attention(n){
 const [a,b]=query[n-1],scores=keys.slice(0,n).map(([x,y])=>a*x+b*y);
 const exp=scores.map(Math.exp),total=exp.reduce((x,y)=>x+y,0);
 return {scores,weights:exp.map(v=>v/total)}
}
const worked=attention(4);
$('example').innerHTML=worked.weights.map((w,i)=>'<tr><td>'+tokens[i]+'</td><td>['+keys[i]+']</td><td>['+vals[i]+']</td><td>'+worked.scores[i]+'</td><td>'+(100*w).toFixed(1)+'%</td></tr>').join('');
let n=4,cached=true;
function draw(animate=false){
 const grid=$('drawing'),{scores,weights}=attention(n);
 const labels=['位置','','K','V','得分','权重'];
 if(!grid.children.length){
  for(let row=0;row<labels.length;row++){
   const label=document.createElement('div');label.className='axis';label.textContent=labels[row];grid.append(label);
   for(let i=0;i<tokens.length;i++){
    const c=document.createElement('div');grid.append(c);
    if(row===0)c.textContent=tokens[i];
    if(row===1)c.innerHTML=icon('arrow');
    if(row===5)c.innerHTML='<div class="stem"><i></i></div><span></span>';
   }
  }
 }
 const cell=(row,i)=>grid.children[8*row+i+1];
 tokens.forEach((token,i)=>{
  const active=i<n,fresh=active&&(!cached||i===n-1),blink=fresh&&animate?' enter':'';
  cell(0,i).className='tok'+(i===n-1?' here':active?'':' gone');
  cell(1,i).className='arrow'+blink;cell(1,i).style.visibility=fresh?'visible':'hidden';
  for(const row of [2,3]){
   const c=cell(row,i);c.className='vec '+(active?(fresh?'fresh':'saved'):'blank')+blink;
   c.textContent=active?(row===2?keys:vals)[i].join(mobile.matches?'\n':'  '):'·'
  }
  const score=cell(4,i);score.className='axis';score.textContent=active?scores[i]:'–';
  const w=cell(5,i);w.className='weight';
  w.querySelector('i').style.setProperty('--bar',(weights[i]||0)*100+'%');
  w.querySelector('span').textContent=active?Math.round(weights[i]*100)+'%':'–'
 });
 $('qvec').textContent='q = ['+query[n-1].join(', ')+']';
 const count=cached?1:n;
 $('word').textContent=tokens[n-1];$('writes').textContent=count;$('reads').textContent=n;
 $('all').textContent=cached?n:n*(n+1)/2;
 for(const [id,on] of [['cache',cached],['plain',!cached]])$(id).setAttribute('aria-pressed',String(on));
 grid.setAttribute('aria-label','当前读到'+tokens[n-1]+'，本步计算'+count+'对。各位置权重为'+weights.map((w,i)=>tokens[i]+(100*w).toFixed(1)+'%').join('、'));
 }
const move=bindSteps(tokens.length,n,(position,animate)=>{n=position;draw(animate)});
$('cache').onclick=()=>{cached=true;move(n)};$('plain').onclick=()=>{cached=false;move(n)};
mobile.addEventListener('change',()=>draw());
// Model the amount of useful KV data separately from the allocated capacity.
const inputs=['layers','heads','dim','precision','length'];
const fmt=x=>x.toLocaleString('en-US',{maximumFractionDigits:6});
function calc(layers,heads,dim,bytes,t){
 const per=2*layers*heads*dim*bytes,used=per*t/1048576,cap=per*16384/1048576;
 $('lenLabel').textContent=fmt(t)+' Tokens';
 $('res').innerHTML=[2,layers,heads,dim,bytes].join(' × ')+' = '+fmt(per)+' B / Token<br>'+fmt(per)+' × '+fmt(t)+' ÷ 1,048,576<br><b>'+fmt(used)+' MiB</b>';
 $('ratio').textContent=fmt(100*t/16384)+'%';$('fill').style.width=t*100/16384+'%';
 $('used').textContent=fmt(used)+' MiB';$('free').textContent=fmt(cap-used)+' MiB';$('max').textContent=fmt(cap)+' MiB'
}
bindInputs(inputs,[28,8,128,2,4096],calc);
const quiz=[
 ['历史复用','已处理“我爱北京”，现追加“的”。模型、前缀和位置规则没变。对同一层的一个 KV 头，这一步需要新算几对 K、V？',['1 对','4 对','5 对'],0,'旧的四对保持有效。新位置只写一对，但当前查询要看五个位置。',['','四对来自已经读完的前缀。想一想新位置有没有自己的 K 和 V。','五个位置都参与注意力。参与和重新计算是两件事。'],'trace'],
 ['缓存大小','单条序列从 2,048 个位置增加到 4,096 个，KV 头从 8 个减到 4 个。其他条件相同，有效 KV 数据量如何变化？',['减半','不变','翻倍'],1,'位置翻倍，头数减半。两项相乘的结果相同。',['现在每个头要保留多少个位置？','','每个位置存储的 KV 头数也变了。'],'bytes'],
 ['前缀变化','“我爱北京”换成“我去北京”。假设每个字一个 Token，按连续前缀复用，最多能直接沿用多少个位置？',['1 个','3 个','4 个'],0,'从“去”开始，前缀变了。“北”和“京”的字面相同，看到的前文已经不同。',['','找出第一个发生变化的位置，后面的字还能看到原来的前文吗？','即使长度相同，第二个字的输入也变了。'],'why'],
 ['分配策略','运行时已为 8,192 个位置预留固定大小的 KV 缓冲区。已写入的位置从 2,048 增加到 4,096。预留的总容量如何变化？',['不变','翻倍','减半'],0,'变多的是已写入的有效数据。预留总容量仍可容纳 8,192 个位置。',['','写入的数据增多了。题目问的是预留总容量。','区分总容量、已用容量与空余容量。'],'static']
];
