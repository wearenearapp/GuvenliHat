import json,sys,os,html
from playwright.sync_api import sync_playwright
from m2 import M
R='/home/claude/guvenlihat/'; S=R+'store/'
src=open(R+'tools/store_shots.html',encoding='utf8').read()
F='/home/claude/magaza/f/node_modules/@fontsource/'
# başlık1, alt1, b2, a2, b3, a3, b4, a4, üç satır, tanıtım, çipler, anne, mesajlar, bugün, polis, numara1, numara2, [kişiler], harfler
C={
'en':["Numbers not in the contacts can't call","You're told right away by SMS or Telegram, even if you use an iPhone.","Against the “save my number” trick","When a newly added number calls, a clear warning appears on the screen.","Long suspicious calls are ended","Calls with numbers that aren't in the contacts or were just added have a time limit.","Help with one button","Hold the Help button and your family is called one by one and notified.",["Simple and easy to read","Clear text, large buttons","Loved ones always close"],"Protect your loved ones from phone scams",["No ads","No account","5-minute setup"],"Mom","Messages","Today","Police station","555-0142","555-0178",["Emma (daughter)","James (son)","Lily (grandchild)","Neighbor Carol"]],
'de':["Nummern, die nicht in den Kontakten sind, kommen nicht durch","Sie werden sofort per SMS oder Telegram benachrichtigt, auch auf dem iPhone.","Gegen den Trick „Speichern Sie meine Nummer“","Ruft eine neu gespeicherte Nummer an, erscheint ein deutlicher Hinweis.","Lange verdächtige Gespräche werden beendet","Für Nummern, die nicht oder erst seit Kurzem in den Kontakten sind, gilt ein Zeitlimit.","Hilfe mit einer Taste","Hilfe-Taste gedrückt halten: Ihre Angehörigen werden der Reihe nach angerufen und benachrichtigt.",["Einfach und gut lesbar","Klare Schrift, große Tasten","Ihre Lieben immer in der Nähe"],"Schützen Sie Ihre Lieben vor Telefonbetrug",["Keine Werbung","Kein Konto","In 5 Minuten eingerichtet"],"Mama","Nachrichten","Heute","Polizeiwache","0171 3920012","0171 3920034",["Anna (Tochter)","Lukas (Sohn)","Mia (Enkelin)","Nachbarin Helga"]],
'fr':["Les numéros absents des contacts ne peuvent pas appeler","Vous êtes prévenu aussitôt par SMS ou Telegram, même sur iPhone.","Contre le piège «\u00a0enregistrez mon numéro\u00a0»","Quand un numéro ajouté récemment appelle, un avertissement clair s'affiche.","Les longs appels suspects sont coupés","Les appels avec des numéros absents des contacts ou ajoutés récemment ont une durée limitée.","De l'aide avec un seul bouton","En maintenant le bouton d'aide, vos proches sont appelés l'un après l'autre et prévenus.",["Simple et facile à lire","Textes clairs, grands boutons","Vos proches toujours près de vous"],"Protégez vos proches des arnaques téléphoniques",["Sans publicité","Sans compte","Prête en 5 minutes"],"Maman","Messages","Aujourd'hui","Commissariat","06 39 98 01 42","06 39 98 01 78",["Emma (fille)","Louis (fils)","Léa (petite-fille)","Voisine Monique"]],
'es':["Los números que no están en los contactos no pueden llamar","Usted recibe un aviso al momento por SMS o Telegram, aunque use un iPhone.","Contra el truco de «guarde mi número»","Cuando llama un número añadido hace poco, aparece un aviso claro.","Las llamadas largas y sospechosas se cortan","Hay un límite de tiempo con números que no están en los contactos o se acaban de añadir.","Ayuda con un solo botón","Al mantener pulsado el botón de ayuda, se llama y se avisa a la familia por orden.",["Sencilla y fácil de leer","Textos claros, botones grandes","Sus seres queridos siempre cerca"],"Proteja a sus seres queridos de las estafas telefónicas",["Sin anuncios","Sin cuenta","Lista en 5 minutos"],"Mamá","Mensajes","Hoy","Comisaría","••• •• 01 42","••• •• 01 78",["Lucía (hija)","Pablo (hijo)","Sofía (nieta)","Vecina Carmen"]],
'it':["I numeri che non sono nei contatti non possono chiamare","Lei viene avvisato subito via SMS o Telegram, anche se usa un iPhone.","Contro il trucco «salvi il mio numero»","Quando chiama un numero aggiunto da poco, appare un avviso chiaro.","Le chiamate lunghe e sospette vengono interrotte","C'è un limite di tempo con i numeri che non sono nei contatti o aggiunti da poco.","Aiuto con un solo pulsante","Tenendo premuto il pulsante Aiuto, i familiari vengono chiamati in ordine e avvisati.",["Semplice e facile da leggere","Testi chiari, pulsanti grandi","I Suoi cari sempre vicini"],"Protegga i Suoi cari dalle truffe telefoniche",["Senza pubblicità","Senza account","Pronta in 5 minuti"],"Mamma","Messaggi","Oggi","Polizia","••• ••• 0142","••• ••• 0178",["Giulia (figlia)","Marco (figlio)","Sofia (nipote)","Vicina Carla"]],
'pt':["Os números que não estão nos contactos não podem ligar","É avisado de imediato por SMS ou Telegram, mesmo que use um iPhone.","Contra o truque «guarde o meu número»","Quando liga um número adicionado há pouco, aparece um aviso claro.","As chamadas longas e suspeitas são terminadas","Há um limite de tempo com números que não estão nos contactos ou foram adicionados há pouco.","Ajuda com um só botão","Ao manter premido o botão de ajuda, a família é contactada por ordem e avisada.",["Simples e fácil de ler","Textos claros, botões grandes","Quem ama sempre por perto"],"Proteja quem ama das burlas telefónicas",["Sem anúncios","Sem conta","Pronto em 5 minutos"],"Mãe","Mensagens","Hoje","Esquadra da Polícia","••• ••• 142","••• ••• 178",["Ana (filha)","João (filho)","Inês (neta)","Vizinha Rosa"]],
'ar':["الأرقام غير المحفوظة لا يمكنها الاتصال","يصلك إشعار فوراً عبر SMS أو Telegram حتى لو كنت تستخدم iPhone.","ضد حيلة «احفظ رقمي»","عندما يتصل رقم أُضيف حديثاً يظهر تنبيه واضح على الشاشة.","المكالمات الطويلة المريبة تنتهي تلقائياً","للمكالمات مع الأرقام غير المحفوظة أو المضافة حديثاً مدة محددة.","المساعدة بزر واحد","عند الضغط المطوّل على زر المساعدة يتم الاتصال بأقربائك بالترتيب وإشعارهم.",["بسيط وسهل القراءة","نصوص واضحة وأزرار كبيرة","أحباؤك دائماً بقربك"],"احمِ أحباءك من الاحتيال الهاتفي",["بدون إعلانات","بدون حساب","إعداد في 5 دقائق"],"أمي","الرسائل","اليوم","مركز الشرطة","••• ••• 0142","••• ••• 0178",["سارة (ابنتي)","أحمد (ابني)","ليلى (حفيدتي)","جارتي فاطمة"]],
'ur':["رابطوں میں غیر محفوظ نمبر کال نہیں کر سکتے","آپ کو فوراً SMS یا Telegram سے اطلاع ملتی ہے، چاہے آپ iPhone استعمال کریں۔","”میرا نمبر محفوظ کر لیں“ والی چال کے خلاف","نیا شامل کیا گیا نمبر کال کرے تو اسکرین پر واضح تنبیہ آتی ہے۔","لمبی مشکوک کالیں ختم ہو جاتی ہیں","رابطوں میں غیر محفوظ یا نئے شامل نمبروں سے بات کے وقت کی حد ہے۔","ایک بٹن سے مدد","مدد کا بٹن دبائے رکھیں تو گھر والوں کو باری باری کال اور اطلاع جاتی ہے۔",["سادہ اور پڑھنے میں آسان","واضح تحریر، بڑے بٹن","آپ کے پیارے ہمیشہ قریب"],"اپنے پیاروں کو فون فراڈ سے بچائیں",["اشتہار نہیں","اکاؤنٹ نہیں","5 منٹ میں سیٹ اپ"],"امی","پیغامات","آج","پولیس اسٹیشن","••• ••• 0142","••• ••• 0178",["عائشہ (بیٹی)","احمد (بیٹا)","زینب (پوتی)","پڑوسن فاطمہ"]],
'hi':["जो नंबर संपर्कों में नहीं, वे कॉल नहीं कर सकते","आपको SMS या Telegram से तुरंत सूचना मिलती है, चाहे आप iPhone इस्तेमाल करते हों।","“मेरा नंबर सेव कर लें” वाली चाल के खिलाफ़","अभी जोड़ा गया नंबर कॉल करे तो स्क्रीन पर साफ़ चेतावनी दिखती है।","लंबी संदिग्ध कॉल समाप्त हो जाती हैं","संपर्कों में न होने वाले या अभी जोड़े गए नंबरों से बात की समय सीमा होती है।","एक बटन से मदद","मदद बटन दबाए रखने पर परिवार को बारी-बारी से कॉल और सूचना जाती है।",["सरल और पढ़ने में आसान","साफ़ अक्षर, बड़े बटन","आपके अपने हमेशा पास"],"अपनों को फ़ोन ठगी से बचाएँ",["विज्ञापन नहीं","खाता नहीं","5 मिनट में सेटअप"],"माँ","संदेश","आज","पुलिस थाना","••••• •0142","••••• •0178",["प्रिया (बेटी)","राहुल (बेटा)","अनन्या (पोती)","पड़ोसन सुनीता"]],
'bn':["কন্টাক্টে নেই এমন নম্বর কল করতে পারে না","SMS বা Telegram-এ সঙ্গে সঙ্গে খবর পান, iPhone ব্যবহার করলেও।","“আমার নম্বর সেভ করুন” কৌশলের বিরুদ্ধে","নতুন যোগ করা নম্বর কল করলে পর্দায় স্পষ্ট সতর্কতা দেখায়।","দীর্ঘ সন্দেহজনক কল শেষ হয়ে যায়","কন্টাক্টে নেই বা নতুন যোগ করা নম্বরের সঙ্গে কথা বলার সময়সীমা আছে।","এক বোতামেই সাহায্য","সাহায্যের বোতাম চেপে ধরলে পরিবারের সবাইকে পরপর কল ও খবর দেওয়া হয়।",["সরল ও পড়তে সহজ","স্পষ্ট লেখা, বড় বোতাম","প্রিয়জনেরা সবসময় কাছে"],"প্রিয়জনদের ফোন প্রতারণা থেকে বাঁচান",["বিজ্ঞাপন নেই","অ্যাকাউন্ট লাগে না","৫ মিনিটে সেটআপ"],"মা","বার্তা","আজ","থানা","••••• ••0142","••••• ••0178",["মিতা (মেয়ে)","রাহাত (ছেলে)","তিথি (নাতনি)","প্রতিবেশী ফাতেমা"]],
'ja':["連絡先にない番号からは\n電話がかかりません","SMSまたはTelegramで\nすぐにお知らせ。iPhoneでも届きます。","「番号を登録して」\nという手口に","追加されたばかりの番号から着信があると\n画面にはっきり警告が出ます。","長く怪しい通話は\n自動で終了","連絡先にない番号や追加されたばかりの番号との\n通話には時間制限があります。","ボタンひとつで助けを","「助けて」ボタンを長押しすると\nご家族に順番に電話し、お知らせします。",["シンプルで読みやすい","はっきりした文字、大きなボタン","大切な人がいつもそばに"],"大切な人を電話詐欺から守る",["広告なし","アカウント不要","約5分で設定"],"お母さん","メッセージ","今日","警察署","090-••••-0142","090-••••-0178",["美咲（娘）","健太（息子）","さくら（孫）","お隣の田中さん"]],
'ko':["연락처에 없는 번호는\n전화할 수 없습니다","SMS나 Telegram으로 바로 알려 드립니다.\niPhone에서도 받을 수 있습니다.","'제 번호를 저장하세요'\n수법에 대비","새로 추가된 번호가 전화하면\n화면에 분명한 경고가 나타납니다.","길고 수상한 통화는\n자동으로 종료","연락처에 없거나 새로 추가된 번호와의\n통화에는 시간 제한이 있습니다.","버튼 하나로 도움을","도움 버튼을 길게 누르면\n가족에게 차례로 전화하고 알립니다.",["단순하고 읽기 쉽게","또렷한 글씨, 큰 버튼","소중한 사람이 늘 가까이"],"소중한 사람을 전화 사기로부터 지키세요",["광고 없음","계정 필요 없음","5분이면 설정"],"엄마","메시지","오늘","경찰서","010-••••-0142","010-••••-0178",["지민 (딸)","민준 (아들)","서연 (손녀)","옆집 순자"]],
}
FJS="""()=>{
 const fit=(e,ok,min)=>{let s=parseFloat(getComputedStyle(e).fontSize),i=0;while(!ok()&&s>min&&i++<80){s-=.5;e.style.fontSize=s+'px'}return ok()};
 const bad=[];
 document.querySelectorAll('.shot').forEach(sh=>{const cap=sh.querySelector('.cap');
  if(cap.classList.contains('cap3')){cap.querySelectorAll('div').forEach(d=>{d.style.width='fit-content';d.style.margin='0 auto';fit(d,()=>d.offsetWidth<=330,11)||bad.push(sh.id)});}
  else{const h=cap.querySelector('h1'),p=cap.querySelector('p');cap.style.top='26px';cap.style.padding='0 18px';
   fit(h,()=>h.offsetHeight<=74,17)||bad.push(sh.id+' h1');fit(p,()=>p.offsetHeight<=62&&cap.offsetHeight<=150,12)||bad.push(sh.id+' p');}});
 document.querySelectorAll('.row .btn,.tile,.hdr h2,.n,.sub,.nm,.btn,.help b,.help span,.bub').forEach(e=>{const w=e.clientWidth;
   if(e.matches('.row .btn,.tile,.n')||(e.matches('.btn')&&!e.matches('.row .btn')&&(e.style.whiteSpace='nowrap')))fit(e,()=>{const r=document.createRange();r.selectNodeContents(e);return r.getBoundingClientRect().width<=e.getBoundingClientRect().width-6},10)||bad.push('w '+e.textContent)});
 document.querySelectorAll('.row').forEach(r=>{const b=[...r.querySelectorAll('.btn')];const m=Math.min(...b.map(x=>parseFloat(getComputedStyle(x).fontSize)));b.forEach(x=>x.style.fontSize=m+'px')});
 const fg=document.querySelector('.fg p');fit(fg,()=>fg.offsetHeight<=95,22)||bad.push('fg');
 const tg=document.querySelector('.fg .tags');[...tg.children].forEach(s=>{});let k=19;while(tg.scrollWidth>574&&k>13){k-=.5;[...tg.children].forEach(s=>s.style.fontSize=k+'px')}
 if(tg.scrollWidth>580)bad.push('tags');
 document.querySelectorAll('.screen .ui').forEach(u=>{if(u.scrollHeight>760)bad.push('ui '+u.scrollHeight)});
 return bad}"""
# "Arama Bekliyorum" görseli: başlık, alt satır (yalnız yayındaki diller; öbürlerinde görsel üretilmez)
S6={'de':["Erwarten Sie ein Paket oder einen Anruf aus dem Krankenhaus?","Mit einem Tippen kommen so lange, wie Sie möchten, auch Nummern durch, die nicht in den Kontakten sind."],
'fr':["Vous attendez un colis ou un appel de l'hôpital\u00a0?","D'un seul geste, les numéros absents des contacts peuvent aussi appeler, pendant la durée de votre choix."],
'es':["¿Espera un paquete o una llamada del hospital?","Con un toque, los números que no están en los contactos también pueden llamar durante el tiempo que elija."],
'it':["Aspetta un pacco o una chiamata dall'ospedale?","Con un tocco possono chiamare anche i numeri che non sono nei contatti, per il tempo che sceglie."],
'pt':["Espera uma encomenda ou uma chamada do hospital?","Com um toque, os números que não estão nos contactos também podem ligar, durante o tempo que escolher."],
'en':["Expecting a delivery or a hospital call?","With one tap, numbers that aren't in the contacts can call too, for as long as you choose."],
'ar':["تنتظر طرداً أو مكالمة من المستشفى؟","بلمسة واحدة يمكن للأرقام غير المحفوظة الاتصال أيضاً طوال المدة التي تختارها."]}
SIRA={'s4':1,'s6':2,'s2':3,'s3':4,'s5':5,'s1':6}
def build(l):
    J=json.load(open(R+f'app/src/main/assets/lang/{l}.json',encoding='utf8'))
    c=C[l]; e=html.escape; nl=lambda s:e(s).replace('\n','<br>')
    h=src; miss=[]
    def r(a,b):
        nonlocal h
        if a not in h: miss.append(a)
        h=h.replace(a,b)
    r('<h1 style="font-size:23px">Rehberde kayıtlı olmayan<br>numaralar arayamaz</h1>',f'<h1>{nl(c[0])}</h1>')
    r('<p style="margin-top:6px;font-size:13.5px">Size anında SMS veya Telegram ile haber gelir,<br>iPhone kullansanız da.</p>',f'<p>{nl(c[1])}</p>')
    r('"Numaramı kaydedin" tuzağına karşı',nl(c[2])); r('Rehbere yeni eklenen bir numara aradığında<br>ekranda açık bir uyarı görünür.',nl(c[3]))
    r('Uzun şüpheli görüşmeler kesilir',nl(c[4])); r('Rehberde kayıtlı olmayan ya da yeni eklenen<br>numaralarla görüşme süresi sınırlanır.',nl(c[5]))
    r('Tek tuşla yardım',nl(c[6])); r('Yardım düğmesine basılı tutunca<br>yakınlarınız sırayla aranır ve haber alır.',nl(c[7]))
    for a,b in zip(['Kolay okunur ve sade','Net yazılar, belirgin tuşlar','Sevdikleriniz her zaman yakınınızda'],c[8]): r(a,e(b))
    r('Sevdiklerinizi telefon<br>dolandırıcılarından koruyun',e(c[9]))
    for a,b in zip(['Reklamsız','Hesap gerekmez','Veriler telefonda'],c[10]): r(a,e(b))
    ltr=lambda n:'\u2068'+n+'\u2069'
    mom,pol,n1,n2=c[11],c[14],ltr(c[15]),ltr(c[16])
    g=lambda k:J[k]
    pre=f'WeAreNear ({mom}): '
    r('WeAreNear (Annem): Rehberde kayıtlı olmayan 0599 000 12 34 numarası aradı, arama engellendi. [10:12]',e(pre+g('Rehberde kayıtlı olmayan {0} numarası aradı, arama engellendi.').replace('{0}',n1)+' [10:12]'))
    r('WeAreNear (Annem): Polis Merkezi (0599 000 56 78, rehbere yeni eklendi) ile 10 dakika konuştu, görüşme kapandı. Bir arayıp sorun. [14:15]',
      e(pre+g('{0} ile {1} dakika konuştu, görüşme kapandı. Bir arayıp sorun.').replace('{0}',f"{pol} ({n2}{g(', rehbere yeni eklendi')})").replace('{1}','10')+' [14:15]'))
    r('WeAreNear (Annem): Az önce görüşmesi kesilen 0599 000 56 78 numarası tekrar aradı, engellendi. [14:16]',e(pre+g('Az önce görüşmesi kesilen {0} numarası tekrar aradı, engellendi.').replace('{0}',n2)+' [14:16]'))
    r('>A</div><div><b>Annem</b><small>Mesajlar</small>',f'>{mom[0]}</div><div><b>{mom}</b><small>{c[12]}</small>'); r('>Bugün<',f'>{c[13]}<')
    r('Bu konuşma güvenliğiniz için sonlandırıldı.',e(g('Bu konuşma güvenliğiniz için sonlandırıldı.')))
    r('🆘 Yardım çağrısı gönderildi.<br>Yakınlarınıza haber verildi.',nl(g('🆘 Yardım çağrısı gönderildi.\nYakınlarınıza haber verildi.')))
    r('⏳&nbsp; Arama Bekliyorum',e(g('⏳  Arama Bekliyorum')))
    r('⚠ Rehbere Yeni Eklendi',e(g('⚠ Rehbere Yeni Eklendi'))); r('Polis Merkezi',pol); r('color:var(--bluedark)">P<','color:var(--bluedark)">'+pol[0]+'<')
    for a in ['✓ Koruma Açık','Sizi Arıyor','Yanlışlıkla bastım, sorun yok','🛡 Güvenli']: r(a,e(g(a)))
    r('<b>Yardım</b>',f"<b>{e(g('Yardım'))}</b>"); r('3 saniye basılı tutun',e(g('3 saniye basılı tutun')))
    r('>Yakınlarım<',f">{e(g('Yakınlarım'))}<")
    r('>Aç<',f">{e(g('Aç'))}<");r('>Reddet<',f">{e(g('Reddet'))}<");r('>Tamam<',f">{e(g('Tamam'))}<")
    for k in ['Rehber','Aramalar','Tuşlar']: r(f'</div>{k}</div>',f'</div>{e(g(k))}</div>')
    if l in S6:
        r('Kargo mu, hastane mi bekliyorsunuz?',e(S6[l][0])); r('Tek dokunuşla, seçtiğiniz süre boyunca<br>rehberde kayıtlı olmayanlar da arayabilir.',e(S6[l][1]))
        for k in ['Hastane ya da kargo gibi bir arama mı bekliyorsunuz?','Seçtiğiniz süre boyunca rehberde kayıtlı olmayanlar da arayabilir. Ailenize haber verilir.','Vazgeç']: r(k,e(g(k)))
        for n in (15,30,45,60): r(f'>{n} Dakika<',f">{e(g('{0} Dakika').replace('{0}',str(n)))}<")
    else: h=h[:h.index('<!-- ===== 6:')]+h[h.index('<!-- ===== 2:'):]
    fam=g('⚙ Aile') if '⚙ Aile' in J else None
    if fam: r('⚙ Aile',e(fam))
    else: miss.append('AİLE')
    for a,i,b in zip(['Ayşe (Kızım)','Mehmet (Oğlum)','Zeynep Torunum','Komşu Fatma'],'AMZF',c[17]):
        r(f'">{i}</div><div class="n">{a}',f'">{b[0]}</div><div class="n">{e(b)}')
    ff=''.join(f"@font-face{{font-family:{n};font-weight:{w};src:url('file://{F}noto-sans-{n.lower()}/files/noto-sans-{n.lower()}-{n.lower()}-{w}-normal.woff2')}}" for n in('Arabic','Devanagari','Bengali') for w in(400,700))
    cjk={'ja':'"Noto Sans CJK JP",','ko':'"Noto Sans CJK KR",'}.get(l,'')
    css=ff+f'body{{font-family:Inter,Arabic,Devanagari,Bengali,{cjk}"Noto Color Emoji",sans-serif!important;overflow-wrap:break-word}}.cap h1{{text-wrap:balance}}.cap p,.fg p{{text-wrap:balance}}.tile{{min-width:0;text-align:center;line-height:1.15}}.bar{{gap:6px}}.row .btn{{flex:1 1 0;min-width:0;padding:12px 4px;white-space:nowrap}}.n{{white-space:nowrap}}'
    if l in('ar','ur'): css+='.cap,.ui,.fg{direction:rtl}.fg .tx{margin-left:0;margin-right:60px}.help .circ{margin-right:0;margin-left:16px}.mh .av{margin:0 0 0 12px}.bub{margin:12px 14px 0 56px;border-radius:18px 18px 6px 18px}.bub .tm{text-align:left}.status{direction:ltr}.cap h1,.cap3 div,.fg h1{letter-spacing:0!important}'
    if l in('hi','bn','ja','ko'): css+='.cap h1,.cap3 div{letter-spacing:0!important}'
    if l in('ko','ja'): css+='body{word-break:keep-all}' if l=='ko' else ''
    h=h.replace('</style>',css+'</style>').replace('lang="tr"',f'lang="{l}"').replace('../store/','file://'+S)
    import re
    h=re.sub('\u2068(.*?)\u2069',r'<bdi style="white-space:nowrap">\1</bdi>',h)
    left=re.findall(r'[^<>"]*[ğışİŞĞ][^<>"]*',h.split('</style>')[1]); left=[x for x in left if '=====' not in x]
    return h,miss,left
if __name__=='__main__':
    ls=sys.argv[1:] or list(C)
    with sync_playwright() as p:
        b=p.chromium.launch(executable_path='/usr/bin/google-chrome',args=['--no-sandbox'])
        for l in ls:
            h,miss,left=build(l); d=S+l; os.makedirs(d,exist_ok=True)
            f=f'/home/claude/magaza/{l}.html'; open(f,'w',encoding='utf8').write(h)
            pg=b.new_page(viewport={'width':1200,'height':800},device_scale_factor=3); pg.goto('file://'+f); pg.evaluate('document.fonts.ready'); pg.wait_for_timeout(300)
            bad=pg.evaluate(FJS); print(l,'eksik',miss,'kalan',left,'taşan',bad)
            for s,n in (SIRA if l in S6 else {'s4':1,'s2':2,'s3':3,'s5':4,'s1':5}).items(): pg.locator('#'+s).screenshot(path=f'{d}/{n}.jpg',type='jpeg',quality=93)
            pg.close()
            pg=b.new_page(viewport={'width':1200,'height':800}); pg.goto('file://'+f); pg.wait_for_timeout(300); pg.evaluate(FJS); pg.locator('#fg').screenshot(path=f'{d}/tanitim-1024x500.jpg',type='jpeg',quality=93); pg.close()
            t,k,u=M[l]; open(d+'/listing.txt','w',encoding='utf8').write(f'TITLE\n{t}\n\nSHORT DESCRIPTION\n{k}\n\nFULL DESCRIPTION\n{u}\n')
