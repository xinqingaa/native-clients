// Only the author needs Node. Generated pages contain all their runtime assets.
import { readFileSync, writeFileSync, existsSync, readdirSync, mkdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';

const root = fileURLToPath(new URL('../../courses/edge-ai/', import.meta.url));
const author = fileURLToPath(new URL('./', import.meta.url));
const check = process.argv.includes('--check');
const read = file => readFileSync(join(author, file), 'utf8').trimEnd();
const template = name => readFileSync(new URL(name, import.meta.url), 'utf8');
const escape = s => s.replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;');
function render(text, data) {
  return text.replace(/{{(\w+)}}/g, (_, key) => {
    if (!Object.hasOwn(data,key)) throw Error('未知模板变量 ' + key);
    return data[key];
  });
}

const labels = ['推理基础', '引擎执行', '语音知识', '性能治理'];
const prerequisites = JSON.parse(read('source/prerequisites.json'));
const stages = [], units = new Map();
let stage, question;
for (const line of read('../../docs/edge-ai/curriculum.md').split('\n')) {
  const header = line.match(/^## ([一二三四])、(.+)$/);
  if (header) {
    const index = stages.length;
    stage = {key:'ABCD'[index], label:labels[index], title:escape(header[2]), items:[]};
    stages.push(stage);
    question = null;
  } else if (stage && line.startsWith('### ')) {
    question = escape(line.slice(4));
  } else if (stage && line.startsWith('**阶段实践**')) {
    stage.goal = escape(line.slice('**阶段实践**'.length).trim());
    stage = null;
  } else if (stage && line.startsWith('| ') && !line.startsWith('| 专题') && !line.startsWith('| ---')) {
    const cells = line.split('|').slice(1,-1).map(s=>escape(s.trim()));
    const [link,topics,task,test] = cells;
    const [,title,id] = link.match(/^\[(.+)\]\(\.\.\/\.\.\/courses\/edge-ai\/index\.html#([A-D]\d{2})\)$/) || [];
    const deps = prerequisites[id];
    if (!question || cells.length!==4 || cells.includes('') || !id?.startsWith(stage.key)
        || units.has(id) || !Array.isArray(deps) || deps.some(x=>!units.has(x))) {
      throw Error('大纲字段、顺序或依赖错误 ' + line);
    }
    const unit = {id,title,question,deps,topics,task,test};
    units.set(id,unit);
    stage.items.push(unit);
  }
}
if (stages.length!==4 || stages.some(s=>!s.goal || !s.items.length)
    || Object.keys(prerequisites).some(id=>!units.has(id))) throw Error('阶段或前置关系不完整');
for (const entry of readdirSync(join(author,'source'),{withFileTypes:true})) {
  if (!entry.isDirectory()) continue;
  const u = units.get(entry.name);
  if (!u) throw Error('目录未收录 ' + entry.name);
  u.file = u.id.toLowerCase()+'.html';
  u.status = existsSync(join(author,'source',u.id,'sample'))?'样章':'已发布';
}
const published = [...units.values()].filter(u=>u.file);
const outputs = new Map();
for (const u of published) {
  const source = name => render(read('source/'+u.id+'/'+name), u);
  const directory = stages.map(s=>{
    const links = s.items.map(v=>{
      const href = v===u?'#intro':v.file||'../index.html#'+v.id;
      return '<a class="navlink" href="'+href+'"'+(v===u?' aria-current="page"':'')+'>'+v.title+'</a>';
    });
    return '<details'+(s.key===u.id[0]?' open':'')+'><summary>'+s.label+'</summary>\n'+links.join('\n')+'\n</details>';
  }).join('\n');
  const page = render(template('reader.html'),{
    ...u,directory,read:source('read.html'),lab:source('lab.html'),
    script:source('lesson.js'),css:source('lesson.css')
  });
  const ids = [...page.matchAll(/\sid="([^"]+)"/g)].map(m=>m[1]);
  if (!ids.includes('intro') || ids.length!==new Set(ids).size) throw Error('检查章节锚点 '+u.id);
  new Function(page.split('<script>')[1].split('</script>')[0]);
  outputs.set('lessons/'+u.file,page);
}
const nav = stages.map(s=>`<a href="#${s.key}">${s.label}</a>`).join('\n');
const sections = stages.map(s=>{
  const rows = s.items.map((u,i)=>{
    const heading = s.items[i-1]?.question===u.question ? '' : `<h3>${u.question}</h3>`;
    const link = u.file ? `<a href="lessons/${u.file}">打开${u.status==='样章'?'样章':'正文'}　→</a>` : '';
    const deps = u.deps.map(id=>`<a href="#${id}">${units.get(id).title}</a>`).join('、');
    return `${heading}<div class="unit" id="${u.id}">
<h4>${u.title}</h4><p>${u.topics}</p>${link}
<details><summary>如何练习</summary>
${deps?'<p>建议先读　'+deps+'</p>':''}
<p>动手观察　${u.task}</p><p>独立判断　${u.test}</p></details></div>`;
  });
  return `<section id="${s.key}"><div class="between"><h2>${s.title}</h2></div>
${rows.join('\n')}
<p class="goal"><b>阶段实践</b>${s.goal}</p></section>`;
});
const first = published[0];
outputs.set('index.html',render(template('map.html'),{
  nav, units:sections.join('\n'),
  featured:first?`<a class="cta" href="lessons/${first.file}">${first.status==='样章'?'体验样章':'开始阅读'}　→</a>`:'',
  summary:'先弄懂手机怎样生成一句话，再读推理引擎，最后做出能从录音中找到依据的离线助手。'+
    (published.length===1 && first.status==='样章' ? '当前可读一篇样章，其余专题可展开查看练习。' : '带阅读入口的专题已提供教学页面。')
}));
if (!check) mkdirSync(join(root,'lessons'), {recursive:true});
for (const name of readdirSync(join(root,'lessons'))) {
  if (name.endsWith('.html') && !outputs.has('lessons/'+name)) throw Error('未关联的产物 '+name);
}
for (const [name,html] of outputs) {
  const path = join(root,name);
  if (existsSync(path) && readFileSync(path,'utf8')===html) continue;
  if (check) throw Error('请重新生成 '+name);
  writeFileSync(path,html);
}
console.log(units.size+' 个专题，'+published.length+' 篇可读，'+outputs.size+' 个产物一致');
