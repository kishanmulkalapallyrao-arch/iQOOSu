# Strict JSON validation; only top-level exclusion objects supply UIDs.
function ws() { while (substr(doc,pos,1) ~ /^[ \t\r\n]$/) pos++ }
function bad() { invalid=1; exit 1 }
function str( c,s,h) {
    if(substr(doc,pos++,1)!="\"") bad()
    s=""
    while(pos<=length(doc)) {
        c=substr(doc,pos++,1)
        if(c=="\"") return s
        if(c ~ /[[:cntrl:]]/) bad()
        if(c=="\\") {
            c=substr(doc,pos++,1)
            if(c=="u") {
                h=substr(doc,pos,4)
                if(length(h)!=4 || h ~ /[^0-9a-fA-F]/) bad()
                pos+=4; s=s "\\u" h
            } else {
                if(c!="\"" && c!="\\" && c!="/" && c!="b" && c!="f" && c!="n" && c!="r" && c!="t") bad()
                s=s "\\" c
            }
        } else s=s c
    }
    bad()
}
function value(depth, c,k,seen,uid,n,t) {
    if(depth>32) bad()
    ws(); c=substr(doc,pos,1)
    if(depth==0 && c!="[") bad()
    if(depth==1 && c!="{") bad()
    if(c=="{") {
        pos++;ws();seen=0
        if(substr(doc,pos,1)!="}") while(1) {
            ws(); k=str(); ws(); if(substr(doc,pos++,1)!=":") bad()
            value(depth+1)
            if(depth==1 && k=="uid") {
                if(seen++ || (type!="string" && type!="number") || val !~ /^[0-9]+$/ || length(val)>10 || val+0>2147483647) bad()
                uid=sprintf("%.0f",val+0)
            }
            ws();c=substr(doc,pos,1); if(c=="}") break
            if(c!=",") bad();pos++
        }
        pos++; if(depth==1) {if(seen!=1) bad(); output=output uid "\n"}
        type="object";val="";return
    }
    if(c=="[") {
        pos++;ws()
        if(substr(doc,pos,1)!="]") while(1) {
            value(depth+1);ws();c=substr(doc,pos,1);if(c=="]") break
            if(c!=",") bad();pos++
        }
        pos++;type="array";val="";return
    }
    if(c=="\"") {val=str();type="string";return}
    t=substr(doc,pos)
    if(match(t,/^-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?/)) {
        val=substr(t,1,RLENGTH);pos+=RLENGTH;type="number";return
    }
    if(match(t,/^(true|false|null)/)) {val=substr(t,1,RLENGTH);pos+=RLENGTH;type="literal";return}
    bad()
}
{ doc=doc $0 "\n"; if(length(doc)>1048576) bad() }
END { if(invalid) exit 1; pos=1;value(0);ws();if(pos<=length(doc)) bad();printf "%s",output }
