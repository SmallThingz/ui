#pragma once
#include <sys/stat.h>
#include <malloc.h>
#include <cstring>
#include <cstdio>
#include <QCryptographicHash>
#include <QTemporaryDir>
#include <QFile>
#include <QScopeGuard>
// Compiled only into the separate optimized QA target. Tests are entered via
// explicit MYTED_* switches in an isolated state directory.
class QtChecks final : public Window {
public:
    bool nativeFileDropSmoke(){
        if(qEnvironmentVariable("MYTED_PRIVATE_NATIVE_DROP")!="1"||
           !QGuiApplication::platformName().startsWith("wayland")||
           !qEnvironmentVariableIsSet("WAYLAND_DISPLAY")||QFileInfo::exists("/home/a"))return false;
        QTemporaryDir directory;
        if(!directory.isValid())return false;
        const auto first=directory.filePath("native file.txt"),second=directory.filePath("native\nline.txt");
        const QStringList expected{first,second};
        for(const auto &path:expected){
            QFile file(path);
            if(!file.open(QIODevice::WriteOnly)||file.write("native fixture\n")!=15)return false;
        }
        resize(800,500);show();
        QApplication::processEvents();
        const auto before=docs.size();
        const QPointer<Editor> origin=current().editor;
        if(!origin||!origin->fileDrop)return false;
        origin->setFocus();
        const auto initial=origin->toPlainText();
        unsigned calls=0,accepted=0;
        const auto actual=origin->fileDrop;
        origin->fileDrop=[&](const QStringList &paths){
            ++calls;
            if(paths!=expected)return false;
            const bool ok=actual(paths);
            if(ok)++accepted;
            return ok;
        };
        auto restore=qScopeGuard([&]{if(origin)origin->fileDrop=actual;});
        // The other private Wayland client supplies these exact raw URI
        // bytes and initiates the compositor seat drag. No synthetic Qt
        // events, clipboard or file picker are used in this branch.
        const auto wire=QUrl::fromLocalFile(first).toEncoded()+"\r\n"+QUrl::fromLocalFile(second).toEncoded()+"\r\n";
        fprintf(stderr,"MYTED_NATIVE_FILE_DROP_READY %s\n",wire.toHex().constData());fflush(stderr);
        QElapsedTimer timer;timer.start();
        while(timer.elapsed()<15000 && calls==0){
            QApplication::processEvents();QThread::msleep(5);
        }
        if(calls!=1||accepted!=1||!origin||origin->retired()||origin->toPlainText()!=initial||
           docs.size()!=before+2)return false;
        bool foundFirst=false,foundSecond=false;
        for(const auto &doc:docs){
            if(doc.path==first)foundFirst=doc.editor->toPlainText()=="native fixture\n";
            if(doc.path==second)foundSecond=doc.editor->toPlainText()=="native fixture\n";
        }
        if(!foundFirst||!foundSecond)return false;
        for(const auto &path:expected){
            QFile file(path);
            if(!file.open(QIODevice::ReadOnly)||file.readAll()!="native fixture\n")return false;
        }
        fprintf(stderr,"MYTED_NATIVE_FILE_DROP_COPY_PASS\n");
        return true;
    }

    bool fileDropCopySmoke(){
        // Native Qt Wayland URI offers return a QByteArray from
        // QWaylandMimeData::retrieveData_sys. Base QMimeData::setData
        // instead canonicalizes URI-list into QUrls before retrieval.
        // Exercise the real raw format boundary, never a fake normalized
        // invalid URI that the native recipient could not actually see.
        class RawUriMime final:public QMimeData{
            QByteArray wire_;
        public:
            explicit RawUriMime(QByteArray wire):wire_(std::move(wire)){}
            QStringList formats()const override{
                auto formats=QMimeData::formats();
                if(!formats.contains(QStringLiteral("text/uri-list")))formats.prepend(QStringLiteral("text/uri-list"));
                return formats;
            }
        protected:
            QVariant retrieveData(const QString &format,QMetaType type)const override{
                if(format==QStringLiteral("text/uri-list"))return wire_;
                return QMimeData::retrieveData(format,type);
            }
        };
        QTemporaryDir directory;
        if(!directory.isValid())return false;
        const auto first=directory.filePath("a file.txt"),second=directory.filePath("b\nline.txt");
        for(const auto &path:{first,second}){
            QFile file(path);if(!file.open(QIODevice::WriteOnly)||file.write("fixture\n")!=8)return false;
        }
        QMimeData valid;valid.setUrls({QUrl::fromLocalFile(first),QUrl::fromLocalFile(second)});
        QMimeData invalid;invalid.setUrls({QUrl::fromLocalFile(first),QUrl::fromLocalFile(directory.path())});
        QMimeData remote;remote.setUrls({QUrl(QStringLiteral("https://example.invalid/"))});
        const auto both=Qt::CopyAction|Qt::MoveAction;
        auto copyAccepted=[](const QDropEvent &event){return event.isAccepted()&&event.dropAction()==Qt::CopyAction;};
        // Actual editor viewport overrides, with a synthetic callback
        // that records exactly what was routed and never touches a clipboard.
        Editor editor;editor.resize(500,200);editor.show();
        QApplication::processEvents();
        int received=0;QStringList delivered;bool admit=true;
        editor.fileDrop=[&](const QStringList &paths){++received;delivered=paths;return admit;};
        const QPoint point(10,10);
        auto offer=[&](QMimeData &mime,Qt::DropActions actions){
            QDragEnterEvent enter(point,actions,&mime,Qt::LeftButton,Qt::ShiftModifier);
            QApplication::sendEvent(editor.viewport(),&enter);
            return enter.isAccepted()&&enter.dropAction()==Qt::CopyAction;
        };
        auto drop=[&](QMimeData &mime,Qt::DropActions actions){
            QDropEvent event(point,actions,&mime,Qt::LeftButton,Qt::ShiftModifier);
            QApplication::sendEvent(editor.viewport(),&event);
            return copyAccepted(event);
        };
        if(offer(valid,Qt::MoveAction)||drop(valid,Qt::MoveAction)||received)return false;
        if(offer(invalid,both)||offer(remote,both)||received)return false;
        for(const auto bad:QList<QByteArray>{"file://remote/tmp/x","file://@localhost/tmp/x",
               "file://user:pass@localhost:9/tmp/x","file://localhost:123/tmp/x",
               "file://localhost:/tmp/x","file:///tmp/%FF","file:///tmp/%GG","file:///tmp/%00",
               "file:///tmp/x?ignored=1","file:///tmp/x#ignored","file:relative"}){
            const auto wire=QUrl::fromLocalFile(first).toEncoded()+"\r\n"+bad+"\r\n";
            RawUriMime malformed(wire);
            malformed.setText("ordinary text must not be inserted");
            if(malformed.data("text/uri-list")!=wire||offer(malformed,both)||drop(malformed,both)||
               received||!editor.toPlainText().isEmpty())return false;
        }
        auto localhostUri=QUrl::fromLocalFile(first).toEncoded();
        localhostUri.replace("file:///","file://LOCALHOST/");
        const auto wire=localhostUri+"\r\n";
        RawUriMime localhost(wire);
        if(localhost.data("text/uri-list")!=wire||!offer(localhost,both))return false;
        QDropEvent localhostDrop(point,both,&localhost,Qt::LeftButton,Qt::ShiftModifier);
        if(ted_file_drop::paths(localhostDrop,true)!=QStringList{first})return false;
        if(!offer(valid,both))return false;
        QDragMoveEvent move(point,both,&valid,Qt::LeftButton,Qt::ShiftModifier);
        QApplication::sendEvent(editor.viewport(),&move);
        if(!copyAccepted(move)||!drop(valid,both)||received!=1||delivered!=QStringList{first,second})return false;
        admit=false;
        if(!offer(valid,both)||drop(valid,both)||received!=2)return false;
        // The source can change between drag enter and drop. A mixed
        // invalid file-list is never dispatched partially.
        admit=true;
        if(!offer(valid,both))return false;
        valid.setUrls({QUrl::fromLocalFile(first),QUrl::fromLocalFile(directory.filePath("missing"))});
        if(drop(valid,both)||received!=2)return false;
        valid.setUrls({QUrl::fromLocalFile(first),QUrl::fromLocalFile(second)});
        editor.retire();
        if(offer(valid,both)||drop(valid,both)||received!=2)return false;

        // Window path opens real disposable files without changing them,
        // and refuses Move even when the source provides no Copy option.
        const auto count=docs.size();
        QDragEnterEvent windowMove(point,Qt::MoveAction,&valid,Qt::LeftButton,Qt::ShiftModifier);
        dragEnterEvent(&windowMove);
        QDropEvent refused(point,Qt::MoveAction,&valid,Qt::LeftButton,Qt::ShiftModifier);
        dropEvent(&refused);
        if(windowMove.isAccepted()||refused.isAccepted()||docs.size()!=count)return false;
        QDropEvent invalidWindow(point,both,&invalid,Qt::LeftButton,Qt::ShiftModifier);
        dropEvent(&invalidWindow);
        if(invalidWindow.isAccepted()||docs.size()!=count)return false;
        QDragEnterEvent windowEnter(point,both,&valid,Qt::LeftButton,Qt::ShiftModifier);
        dragEnterEvent(&windowEnter);
        QDragMoveEvent windowHover(point,both,&valid,Qt::LeftButton,Qt::ShiftModifier);
        dragMoveEvent(&windowHover);
        QDropEvent windowDrop(point,both,&valid,Qt::LeftButton,Qt::ShiftModifier);
        dropEvent(&windowDrop);
        if(!copyAccepted(windowEnter)||!copyAccepted(windowHover)||!copyAccepted(windowDrop))return false;
        bool foundFirst=false,foundSecond=false;
        for(const auto &doc:docs){foundFirst|=doc.path==first;foundSecond|=doc.path==second;}
        if(!foundFirst||!foundSecond)return false;
        for(const auto &path:{first,second}){QFile file(path);if(!file.open(QIODevice::ReadOnly)||file.readAll()!="fixture\n")return false;}
        // A failed initial pager read must not register an empty document
        // that a later open would focus as a false success.
        const auto beforePage=docs.size();
        const QPointer<Editor> previous=current().editor;
        const auto missingPage=directory.filePath("unavailable-page.txt");
        if(openLarge(missingPage)||docs.size()!=beforePage||current().editor!=previous)return false;
        if(restoreDocument(QJsonObject{{"large",true},{"path",missingPage},{"dirty",false}})||
           docs.size()!=beforePage||current().editor!=previous)return false;
        {QFile file(missingPage);if(!file.open(QIODevice::WriteOnly)||file.write("now readable")!=12)return false;}
        if(!openPath(missingPage)||current().path!=missingPage||current().editor->toPlainText()!="now readable")return false;
        const auto lostPage=directory.filePath("missing-dirty");
        if(!restoreDocument(QJsonObject{{"large",true},{"path",lostPage},{"dirty",true},
                 {"name","recover"},{"text","unsaved page"}})||!current().path.isEmpty()||
           current().editor->toPlainText()!="unsaved page"||!current().editor->document()->isModified())return false;
        // Ordinary text-only drag still follows native QPlainTextEdit.
        Editor text;text.resize(500,200);text.show();text.setPlainText("abc");
        auto cursor=text.textCursor();cursor.movePosition(QTextCursor::End);text.setTextCursor(cursor);
        QApplication::processEvents();
        QMimeData words;words.setText("def");
        const auto at=text.cursorRect().center();
        QDragEnterEvent textEnter(at,Qt::CopyAction,&words,Qt::LeftButton,Qt::NoModifier);
        QApplication::sendEvent(text.viewport(),&textEnter);
        QDropEvent textDrop(at,Qt::CopyAction,&words,Qt::LeftButton,Qt::NoModifier);
        QApplication::sendEvent(text.viewport(),&textDrop);
        if(!textEnter.isAccepted()||!textDrop.isAccepted()||text.toPlainText()!="abcdef")return false;
        fprintf(stderr,"MYTED_FILE_DROP_COPY_PASS\n");
        return true;
    }

    bool replaceAllIdenticalSmoke(){
        QTemporaryDir directory;
        if(!directory.isValid())return false;
        resize(800,500);show();QApplication::processEvents();
        for(const int rows:{2,5000}){
            const QString original=(QString("cat ")+QString("f").repeated(rows==2?4:64)+"\n").repeated(rows);
            const auto path=directory.filePath(QString("identity-%1.txt").arg(rows));
            // Actual CRLF backing input, normalized by the normal open path.
            QByteArray backing=original.toUtf8();backing.replace("\n","\r\n");
            {QFile f(path);if(!f.open(QIODevice::WriteOnly)||f.write(backing)!=backing.size())return false;}
            if(!openPath(path))return false;
            auto *editor=current().editor;editor->highlight->overrideLanguage="Plain Text";
            if(editor->toPlainText()!=original||editor->document()->isModified())return false;
            int modified=0,changed=0,selected=0;
            auto a=connect(editor,&QPlainTextEdit::modificationChanged,this,[&](bool){++modified;});
            auto b=connect(editor,&QPlainTextEdit::textChanged,this,[&]{++changed;});
            auto c=connect(editor,&QPlainTextEdit::selectionChanged,this,[&]{++selected;});
            auto disconnect=qScopeGuard([&]{QObject::disconnect(a);QObject::disconnect(b);QObject::disconnect(c);});
            const auto identities=[&](bool dirty){
                editor->selectMatches({{0,3},{4,5}});
                auto *doc=editor->document();
                const auto before=editor->toPlainText();
                const auto history=editor->historyJson();
                const auto title=windowTitle();const auto tab=tabs->tabText(stack->currentIndex());
                const auto extras=editor->extra;
                if(extras.size()!=1)return false;
                const auto caret=editor->textCursor();
                modified=changed=selected=0;
                const auto check=[&](Search search,const QString &replacement,bool captures,const char *step){
                    const int n=editor->replaceAll(search,replacement,captures);
                    const auto now=editor->textCursor();
                    const bool ok=n==rows&&editor->document()==doc&&editor->toPlainText()==before&&
                        editor->historyJson()==history&&editor->document()->isModified()==dirty&&
                        windowTitle()==title&&tabs->tabText(stack->currentIndex())==tab&&
                        now.anchor()==caret.anchor()&&now.position()==caret.position()&&
                        editor->extra.size()==extras.size()&&editor->extra.first().anchor==extras.first().anchor&&
                        editor->extra.first().pos==extras.first().pos&&!modified&&!changed&&!selected;
                    if(!ok)fprintf(stderr,"REPLACE_ALL_IDENTITY FAIL rows=%d dirty=%d step=%s count=%d pointer_same=%d dirty_now=%d modified=%d changed=%d selected=%d\n",
                        rows,dirty,step,n,editor->document()==doc,editor->document()->isModified(),modified,changed,selected);
                    return ok;
                };
                return check(Search("cat",false),"cat",false,"literal")&&
                    check(Search("(cat)"),"$1",true,"capture")&&
                    check(Search("(?=cat)"),QString(),true,"zero width")&&
                    check(Search("\n",false),QString(QChar(QChar::ParagraphSeparator)),false,"normalized CRLF backing newline");
            };
            if(!identities(false))return false;
            editor->selectMatches({{int(original.size()),int(original.size())}});
            editor->insertAll("!");
            const QString dirtyOriginal=original+"!";
            if(editor->toPlainText()!=dirtyOriginal||!editor->document()->isModified()||!identities(true))return false;
            modified=changed=selected=0;
            QString expected=dirtyOriginal;expected.replace("cat","fox");
            if(editor->replaceAll(Search("cat",false),"fox",false)!=rows||editor->toPlainText()!=expected||
                !editor->document()->isModified()||!changed)return false;
            editor->undo();
            if(editor->toPlainText()!=dirtyOriginal||!editor->document()->isModified())return false;
            editor->redo();
            if(editor->toPlainText()!=expected||!editor->document()->isModified()||!save())return false;
            QByteArray expectedBytes=expected.toUtf8();expectedBytes.replace("\n","\r\n");
            QFile saved(path);if(!saved.open(QIODevice::ReadOnly)||saved.readAll()!=expectedBytes||editor->document()->isModified())return false;
        }
        fprintf(stderr,"REPLACE_ALL_IDENTITY PASS small/large clean/dirty literal/capture/zero-width/normalized CRLF, unchanged document/carets/history/signals and actual edit undo/redo/save\n");
        return true;
    }

    bool wholeDocumentModifiedSignalSmoke(){
        QTemporaryDir directory;
        if(!directory.isValid())return false;
        auto write=[](const QString &path,const QString &text){
            QFile f(path);const auto bytes=text.toUtf8();
            return f.open(QIODevice::WriteOnly)&&f.write(bytes)==bytes.size();
        };
        auto read=[](const QString &path){
            QFile f(path);return f.open(QIODevice::ReadOnly)?f.readAll():QByteArray();
        };
        auto check=[&](Editor *editor,const QString &text,bool dirty,const QList<bool> &events,
                       const QList<bool> &expected,const char *step){
            const auto index=stack->currentIndex();
            const auto name=current().name;
            const bool ok=current().editor==editor&&editor->toPlainText()==text&&
                editor->document()->isModified()==dirty&&events==expected&&
                windowTitle()==name+(dirty?" *":"")+" - MyTed"&&
                tabs->tabText(index)==name+(dirty?"  *":"");
            if(!ok)fprintf(stderr,"WHOLE_DOCUMENT_MODIFIED FAIL %s actual_dirty=%d expected_dirty=%d signals=%lld expected=%lld title=%s tab=%s\n",
                step,editor->document()->isModified(),dirty,(long long)events.size(),
                (long long)expected.size(),windowTitle().toUtf8().constData(),tabs->tabText(index).toUtf8().constData());
            return ok;
        };
        resize(800,500);show();QApplication::processEvents();
        const auto path=directory.filePath("combined-title.txt");
        const QString original=QString("prefix\n")+
            (QString("TGT ")+QString("f").repeated(2048)+"\n").repeated(160)+"suffix\n";
        QString first=original;first.replace("TGT","z");
        QString second=first;second.replace("z","y");
        if(original.size()<=262144||!write(path,original)||!openPath(path))return false;
        auto *editor=current().editor;editor->highlight->overrideLanguage="Plain Text";
        QList<bool> events;
        auto connection=connect(editor,&QPlainTextEdit::modificationChanged,this,[&](bool dirty){events.append(dirty);});
        auto disconnectFirst=qScopeGuard([&]{QObject::disconnect(connection);});
        auto select=[&](const QString &text,const QString &marker){
            QList<Selection> ranges;
            qsizetype at=0;
            while((at=text.indexOf(marker,at))>=0){
                ranges.append({int(at),int(at+marker.size())});
                at+=marker.size();
            }
            if(ranges.size()!=160||ranges.last().pos-ranges.first().anchor<=262144)return false;
            editor->selectMatches(std::move(ranges));return true;
        };
        if(!check(editor,original,false,events,{},"initial clean")||!select(original,"TGT"))return false;
        editor->insertAll("z");
        if(!check(editor,first,true,events,{true},"combined clean to dirty")||!select(first,"z"))return false;
        events.clear();editor->insertAll("y");
        if(!check(editor,second,true,events,{},"combined dirty to dirty"))return false;
        editor->undo();
        if(!check(editor,first,true,events,{},"undo dirty branch"))return false;
        editor->undo();
        if(!check(editor,original,false,events,{false},"undo saved original"))return false;
        events.clear();editor->redo();
        if(!check(editor,first,true,events,{true},"redo dirty branch"))return false;
        events.clear();editor->redo();
        if(!check(editor,second,true,events,{},"redo second dirty branch"))return false;
        events.clear();
        if(!save()||read(path)!=second.toUtf8()||!check(editor,second,false,events,{false},"save combined"))return false;
        QObject::disconnect(connection);
        disconnectFirst.dismiss();

        // The ordinary Search Replace All optimization uses the same
        // fresh-document branch (>4096 hits and >262144 UTF-16 units).
        const auto replacePath=directory.filePath("replace-title.txt");
        const QString replaceOriginal=(QString("cat ")+QString("f").repeated(64)+"\n").repeated(5000);
        QString replaceEdited=replaceOriginal;replaceEdited.replace("cat","X");
        if(replaceOriginal.size()<=262144||!write(replacePath,replaceOriginal)||!openPath(replacePath))return false;
        editor=current().editor;editor->highlight->overrideLanguage="Plain Text";
        events.clear();
        connection=connect(editor,&QPlainTextEdit::modificationChanged,this,[&](bool dirty){events.append(dirty);});
        auto disconnectSecond=qScopeGuard([&]{QObject::disconnect(connection);});
        if(!check(editor,replaceOriginal,false,events,{},"Replace All initial clean")||
           editor->replaceAll(Search("cat",false),"X",false)!=5000||
           !check(editor,replaceEdited,true,events,{true},"Replace All clean to dirty"))return false;
        events.clear();
        if(editor->replaceAll(Search("X",false),"cat",false)!=5000||
           !check(editor,replaceOriginal,true,events,{},"Replace All dirty to dirty"))return false;
        editor->undo();
        if(!check(editor,replaceEdited,true,events,{},"Replace All undo dirty"))return false;
        editor->undo();
        if(!check(editor,replaceOriginal,false,events,{false},"Replace All undo saved"))return false;
        events.clear();editor->redo();
        if(!check(editor,replaceEdited,true,events,{true},"Replace All redo dirty"))return false;
        events.clear();
        if(!save()||read(replacePath)!=replaceEdited.toUtf8()||
           !check(editor,replaceEdited,false,events,{false},"Replace All saved"))return false;
        fprintf(stderr,"WHOLE_DOCUMENT_MODIFIED PASS combined and Replace All real dirty title/tab, exact one transition, no duplicate, undo/redo/save bytes\n");
        return true;
    }
    bool physicalDeleteSmoke(){
        Editor e;e.resize(600,240);e.highlight->overrideLanguage="Plain Text";e.show();QApplication::processEvents();
        auto reset=[&](const QString &s,QList<Selection> cursors){e.setPlainText(s);e.selectMatches(std::move(cursors));};
        auto key=[&](int k,Qt::KeyboardModifiers mods,const QString &text){
            QKeyEvent event(QEvent::KeyPress,k,mods,text);QApplication::sendEvent(&e,&event);
        };
        auto same=[&](const QString &expected,int pos,const char *why){
            if(e.toPlainText()==expected&&e.textCursor().position()==pos&&e.toPlainText().isValidUtf16())return true;
            fprintf(stderr,"PHYSICAL_DELETE FAIL %s text=%s pos=%d\n",why,e.toPlainText().toUtf8().toHex().constData(),e.textCursor().position());return false;
        };
        const QString del(QChar(0x7f)),back(QChar(8));
        reset("abc",{{1,1}});key(Qt::Key_Delete,Qt::NoModifier,del);
        if(!same("ac",1,"native DEL payload"))return false;
        e.undo();if(!same("abc",1,"undo DEL"))return false;
        key(Qt::Key_Delete,Qt::KeypadModifier,del);if(!same("ac",1,"keypad DEL"))return false;
        reset("abc",{{1,1}});key(Qt::Key_Backspace,Qt::NoModifier,back);if(!same("bc",0,"backspace"))return false;
        reset("abc",{{1,1}});key(Qt::Key_Delete,Qt::NoModifier,{});if(!same("ac",1,"empty Delete payload"))return false;
        reset("one two",{{0,0}});key(Qt::Key_Delete,Qt::ControlModifier,del);if(!same("two",0,"word Delete"))return false;
        reset("one two",{{7,7}});key(Qt::Key_Backspace,Qt::ControlModifier,back);if(!same("one ",4,"word Backspace"))return false;
        reset("a\nb",{{1,1}});key(Qt::Key_Delete,Qt::NoModifier,del);if(!same("ab",1,"join line"))return false;
        reset("abc",{{3,1}});key(Qt::Key_Delete,Qt::NoModifier,del);if(!same("a",1,"selected Delete"))return false;
        reset("abcd",{{0,0},{2,2}});key(Qt::Key_Delete,Qt::NoModifier,del);
        if(!same("bd",0,"multiple carets")||e.extra.size()!=1||e.extra[0].pos!=1)return false;
        for(const QString g:{QStringLiteral("😀"),QStringLiteral("e\u0301"),QStringLiteral("👩🏽‍💻")}){
            reset(g+"x",{{0,0}});key(Qt::Key_Delete,Qt::NoModifier,del);if(!same("x",0,"whole grapheme forward"))return false;
            reset(g+"x",{{int(g.size()),int(g.size())}});key(Qt::Key_Backspace,Qt::NoModifier,back);
            if(!same("x",0,"whole grapheme backward"))return false;
        }
        reset("x",{{1,1}});const auto nodes=e.historyJson()["nodes"].toArray().size();
        key(Qt::Key_Delete,Qt::NoModifier,del);if(!same("x",1,"EOF")||e.historyJson()["nodes"].toArray().size()!=nodes)return false;
        for(const QString bad:{del,QString(QChar(0x85)),QStringLiteral("a")+del,QString(QChar(0xd800))}){
            reset("ab",{{1,1}});key(Qt::Key_A,Qt::NoModifier,bad);if(!same("ab",1,"invalid physical text"))return false;
            reset("ab",{{0,0},{2,2}});key(Qt::Key_A,Qt::GroupSwitchModifier,bad);if(!same("ab",0,"invalid AltGr text"))return false;
        }
        reset("",{{0,0}});const auto unicode=QStringLiteral("😀e\u0301\u200d");
        key(Qt::Key_unknown,Qt::NoModifier,unicode);if(!same(unicode,int(unicode.size()),"valid Unicode text"))return false;
        reset("ab",{{0,0},{2,2}});key(Qt::Key_E,Qt::GroupSwitchModifier,QStringLiteral("€"));
        if(!same(QStringLiteral("€ab€"),1,"AltGr multi insert"))return false;
        reset("",{{0,0}});QInputMethodEvent ime;ime.setCommitString(unicode);QApplication::sendEvent(&e,&ime);
        if(!same(unicode,int(unicode.size()),"IME commit"))return false;
        reset("abc",{{1,1}});e.setReadOnly(true);key(Qt::Key_Delete,Qt::NoModifier,del);
        if(!same("abc",1,"read-only Delete"))return false;
        e.setReadOnly(false);key(Qt::Key_Delete,Qt::NoModifier,del);if(!same("ac",1,"editable Delete"))return false;
        // Exercise the real mapped Pager/History with a tiny private file;
        // no 33-MiB fixture is needed to force the direct paged-open route.
        QTemporaryFile mapped;
        if(!mapped.open()||mapped.write("abc\n")!=4||!mapped.flush()||!openLarge(mapped.fileName()))return false;
        auto &d=current();auto *page=d.editor;
        if(!d.largeSize||!page->isReadOnly()||page->toPlainText()!="abc\n")return false;
        page->selectMatches({{1,1}});
        QKeyEvent locked(QEvent::KeyPress,Qt::Key_Delete,Qt::NoModifier,del);
        QApplication::sendEvent(page,&locked);
        if(page->toPlainText()!="abc\n"||!enablePageEdit(d))return false;
        QKeyEvent unlocked(QEvent::KeyPress,Qt::Key_Delete,Qt::NoModifier,del);
        QApplication::sendEvent(page,&unlocked);
        if(page->toPlainText()!="ac\n"||page->textCursor().position()!=1||!mapped.seek(0)||mapped.readAll()!="abc\n")return false;
        fprintf(stderr,"PHYSICAL_DELETE PASS native-payload, keypad, word/selection, grapheme, UTF16 text/IME and mapped page\n");return true;
    }
    bool nativeTextPayloadSmoke(){
        Editor e;e.resize(600,240);e.highlight->overrideLanguage="Plain Text";
        e.show();QApplication::processEvents();
        const auto reset=[&](const QString &s,QList<Selection> cursors){
            e.setPlainText(s);e.selectMatches(std::move(cursors));
        };
        for(const QChar marker:{QChar(0xfeff),QChar(0xfffe)}){
            const QString payload=QString(marker)+"x";
            reset("ab",{{1,1}});
            QKeyEvent key(QEvent::KeyPress,Qt::Key_unknown,Qt::NoModifier,payload);
            QApplication::sendEvent(&e,&key);
            if(e.toPlainText()!="a"+payload+"b"||e.textCursor().position()!=3)return false;
            e.undo();if(e.toPlainText()!="ab"||e.textCursor().position()!=1)return false;
            e.redo();if(e.toPlainText()!="a"+payload+"b")return false;
            reset("a"+payload,{{0,0}});
            QKeyEvent single(QEvent::KeyPress,Qt::Key_Delete,Qt::NoModifier,QString(QChar(0x7f)));
            QApplication::sendEvent(&e,&single);
            if(e.toPlainText()!=payload||e.textCursor().position()!=0)return false;
            // Exactly 32 disjoint Delete spans take the combined planner.
            // The unit immediately after the first erased span is retained
            // text, not an encoding marker, and must survive unchanged.
            const QString original="a"+payload+QStringLiteral("ab").repeated(31);
            QList<Selection> ranges{{0,0}};
            for(int i=0;i<31;++i)ranges.append({3+2*i,3+2*i});
            reset(original,ranges);
            QKeyEvent erase(QEvent::KeyPress,Qt::Key_Delete,Qt::NoModifier,QString(QChar(0x7f)));
            QApplication::sendEvent(&e,&erase);
            const QString expected=payload+QStringLiteral("b").repeated(31);
            if(e.toPlainText()!=expected||e.textCursor().position()!=0||e.extra.size()!=31)return false;
            e.undo();if(e.toPlainText()!=original)return false;
            e.redo();if(e.toPlainText()!=expected)return false;
        }
        const QString marker(QChar(0xfeff));
        reset(marker+"x",{{2,2}});
        if(e.replaceAll(Search("x",false),"y",false)!=1||e.toPlainText()!=marker+"y")return false;
        // A real mapped clipboard payload can begin with U+FEFF inside a
        // file, after an unrelated previous line; it is not a file BOM.
        QTemporaryFile mapped;
        const QByteArray bytes="before\n"+(marker+"whole\n").toUtf8();
        if(!mapped.open()||mapped.write(bytes)!=bytes.size()||!mapped.flush()||!openLarge(mapped.fileName()))return false;
        auto *page=current().editor;
        page->selectMatches({{8,8}});
        page->copySelection(false);
        QElapsedTimer timer;timer.start();
        while(timer.elapsed()<15000&&page->mappedLinewiseBusy()){
            QApplication::processEvents();QThread::msleep(2);
        }
        const QString line=marker+"whole\n";
        if(page->mappedLinewiseBusy()||QApplication::clipboard()->text()!=line||
           !enablePageEdit(current()))return false;
        page->pasteAll();timer.restart();
        while(timer.elapsed()<15000&&page->mappedLinewiseBusy()){
            QApplication::processEvents();QThread::msleep(2);
        }
        if(page->mappedLinewiseBusy()||page->toPlainText()!="before\n"+line+line||
           page->textCursor().position()!=7+line.size()||!page->document()->isModified())return false;
        fprintf(stderr,"NATIVE_TEXT_PAYLOAD PASS typed BOM-like units, single/combined Delete, Search replace, mapped copy/paste\n");
        return true;
    }
    bool nativeDeleteSmoke(){
        if(qEnvironmentVariable("MYTED_PRIVATE_NATIVE_DELETE")!="1"||
           !QGuiApplication::platformName().startsWith("wayland")||
           !qEnvironmentVariableIsSet("WAYLAND_DISPLAY")||QFileInfo::exists("/home/a"))return false;
        class NativeEditor final:public Editor{
        public:
            unsigned deletes=0;QString payload;
        protected:
            void keyPressEvent(QKeyEvent *e)override{
                if(e->key()==Qt::Key_Delete){++deletes;payload=e->text();}
                Editor::keyPressEvent(e);
            }
        } e;
        e.resize(600,240);e.highlight->overrideLanguage="Plain Text";e.setPlainText("abc");e.selectMatches({{1,1}});
        e.show();e.setFocus();QApplication::processEvents();
        fprintf(stderr,"MYTED_NATIVE_DELETE_READY\n");fflush(stderr);
        QElapsedTimer timer;timer.start();
        while(timer.elapsed()<15000&&e.deletes==0){QApplication::processEvents();QThread::msleep(5);}
        if(e.deletes!=1||e.toPlainText()!="ac"||e.textCursor().position()!=1)return false;
        fprintf(stderr,"MYTED_NATIVE_DELETE_PASS payload=%s\n",e.payload.toUtf8().toHex().constData());return true;
    }
    bool pairedDelimiterSmoke() {
        Editor e;e.resize(600,240);e.highlight->overrideLanguage="Plain Text";
        e.show();QApplication::processEvents();
        auto reset=[&](const QString &text,QList<Selection> ranges){
            e.setPlainText(text);e.selectMatches(std::move(ranges));
        };
        auto key=[&](QChar ch){
            QKeyEvent event(QEvent::KeyPress,int(ch.unicode()),Qt::NoModifier,QString(ch));
            QApplication::sendEvent(&e,&event);
        };
        auto erase=[&]{
            QKeyEvent event(QEvent::KeyPress,Qt::Key_Backspace,Qt::NoModifier);
            QApplication::sendEvent(&e,&event);
        };
        auto same=[&](const QString &text,const QList<Selection> &ranges,const char *why){
            const auto c=e.textCursor();
            bool valid=e.toPlainText()==text&&!ranges.isEmpty()&&
                       c.anchor()==ranges[0].anchor&&c.position()==ranges[0].pos&&
                       e.extra.size()+1==ranges.size();
            for(qsizetype i=1;valid&&i<ranges.size();++i)
                valid=e.extra[i-1].anchor==ranges[i].anchor&&e.extra[i-1].pos==ranges[i].pos;
            if(!valid)fprintf(stderr,"PAIRED_DELIMITER FAIL %s actual=%s primary=%d:%d extras=%lld\n",why,
                e.toPlainText().toUtf8().constData(),c.anchor(),c.position(),(long long)e.extra.size());
            return valid;
        };
        for(const QString pair:{QStringLiteral("()"),QStringLiteral("[]"),QStringLiteral("{}"),
                                QStringLiteral("\"\""),QStringLiteral("''")}){
            reset("",{{0,0}});key(pair[0]);
            if(!same(pair,{{1,1}},"auto mate"))return false;
            const auto before=e.historyJson()["nodes"].toArray().size();
            key(pair[1]);if(!same(pair,{{2,2}},"skip existing mate")||
                e.historyJson()["nodes"].toArray().size()!=before)return false;
            e.undo();if(!same("",{{0,0}},"skip does not add undo revision"))return false;
            e.redo();if(!same(pair,{{2,2}},"redo exact skipped caret"))return false;
            reset("",{{0,0}});key(pair[0]);erase();
            if(!same("",{{0,0}},"empty pair backspace"))return false;
            e.undo();if(!same(pair,{{1,1}},"paired erase original caret undo"))return false;
        }
        reset("word",{{2,2}});key('(');
        if(!same("wo(rd",{{3,3}},"before word literal bracket"))return false;
        reset("dont",{{3,3}});key('\'');
        if(!same("don't",{{4,4}},"apostrophe literal"))return false;
        reset("word",{{4,4}});key('"');
        if(!same("word\"",{{5,5}},"quote after word literal"))return false;
        reset("\\",{{1,1}});key('"');
        if(!same("\\\"",{{2,2}},"escaped quote literal"))return false;
        reset("\\\\",{{2,2}});key('"');
        if(!same("\\\\\"\"",{{3,3}},"even escape permits pair"))return false;
        reset("a)",{{1,1}});key(')');
        if(!same("a)",{{2,2}},"existing bracket skip"))return false;
        reset("a",{{1,1}});key(')');
        if(!same("a)",{{2,2}},"unmatched closing literal"))return false;
        reset(QStringLiteral(")\u0301"),{{0,0}});key(')');
        if(!same(QStringLiteral("))\u0301"),{{1,1}},"marked closer is literal, not an interior grapheme skip"))return false;
        e.undo();if(!same(QStringLiteral(")\u0301"),{{0,0}},"marked closer undo"))return false;
        e.redo();if(!same(QStringLiteral("))\u0301"),{{1,1}},"marked closer redo"))return false;
        reset(QStringLiteral("\"\u200d"),{{0,0}});key('"');
        if(!same(QStringLiteral("\"\"\u200d"),{{1,1}},"joined quote is literal without auto-mate"))return false;
        reset(QStringLiteral("é)界"),{{1,1}});
        const auto standalone=e.historyJson()["nodes"].toArray().size();
        key(')');
        if(!same(QStringLiteral("é)界"),{{2,2}},"standalone non-ASCII neighbors still skip")||
           e.historyJson()["nodes"].toArray().size()!=standalone)return false;
        reset(QStringLiteral(")\u0301 )界"),{{3,3},{0,0}});key(')');
        if(!same(QStringLiteral("))\u0301 )界"),{{5,5},{1,1}},"mixed marked literal and standalone skip"))return false;
        e.undo();if(!same(QStringLiteral(")\u0301 )界"),{{3,3},{0,0}},"mixed marked undo"))return false;
        const auto unicode=QStringLiteral("😀\nabc");
        reset(unicode,{{int(unicode.size()),0}});key('{');
        if(!same("{"+unicode+"}",{{int(unicode.size()+1),1}},"reversed multiline Unicode wrap"))return false;
        e.undo();if(!same(unicode,{{int(unicode.size()),0}},"wrap undo direction"))return false;
        e.redo();if(!same("{"+unicode+"}",{{int(unicode.size()+1),1}},"wrap redo direction"))return false;
        reset("ab cd",{{5,3},{0,2}});key('[');
        if(!same("[ab] [cd]",{{8,6},{1,3}},"unsorted primary and secondary wrap"))return false;
        auto layoutKey=[&](int code,Qt::KeyboardModifiers mods,const QString &text){
            QKeyEvent event(QEvent::KeyPress,code,mods,text);
            QApplication::sendEvent(&e,&event);
        };
        reset(QStringLiteral("]\u0301"),{{0,0}});
        layoutKey(Qt::Key_9,Qt::GroupSwitchModifier,"]");
        if(!same(QStringLiteral("]]\u0301"),{{1,1}},"layout marked closer is literal"))return false;
        reset("ab cd",{{5,5},{2,2}});
        layoutKey(Qt::Key_Left,Qt::ControlModifier|Qt::ShiftModifier,{});
        if(!same("ab cd",{{5,3},{2,0}},"extend both words backwards"))return false;
        layoutKey(Qt::Key_8,Qt::GroupSwitchModifier,"[");
        if(!same("[ab] [cd]",{{8,6},{3,1}},"layout wrap both words"))return false;
        e.undo();
        if(!same("ab cd",{{5,3},{2,0}},"layout undo restores both anchors"))return false;
        e.redo();
        if(!same("[ab] [cd]",{{8,6},{3,1}},"layout redo restores direction"))return false;
        reset("abc",{{3,0}});
        layoutKey(Qt::Key_7,Qt::GroupSwitchModifier|Qt::ShiftModifier,"{");
        if(!same("{abc}",{{4,1}},"shifted layout wrap"))return false;
        reset(" ",{{0,0},{1,1}});
        layoutKey(Qt::Key_8,Qt::GroupSwitchModifier,"[");
        if(!same("[] []",{{1,1},{4,4}},"layout pairs"))return false;
        const auto nodes=e.historyJson()["nodes"].toArray().size();
        layoutKey(Qt::Key_9,Qt::GroupSwitchModifier,"]");
        if(!same("[] []",{{2,2},{5,5}},"layout skip")||
           e.historyJson()["nodes"].toArray().size()!=nodes)return false;
        reset(" ",{{0,0},{1,1}});
        QInputMethodEvent literal;literal.setCommitString("[");
        QApplication::sendEvent(&e,&literal);
        if(!same("[ [",{{1,1},{3,3}},"layout delimiter via IME stays literal"))return false;
        reset(" ",{{0,0},{1,1}});
        auto preedit=[&]{return e.textCursor().block().layout()->preeditAreaText();};
        const auto beforeCompose=e.historyJson()["nodes"].toArray().size();
        QInputMethodEvent prior(QStringLiteral("old"),{});
        QApplication::sendEvent(&e,&prior);
        if(preedit()!=QStringLiteral("old")||!same(" ",{{0,0},{1,1}},"IME prior segment transient")||
           e.historyJson()["nodes"].toArray().size()!=beforeCompose)return false;
        const auto composing=QStringLiteral("かな");
        QTextCharFormat marked;marked.setFontUnderline(true);marked.setForeground(QColor(173,41,127));
        auto attributes=[&](int end){
            return QList<QInputMethodEvent::Attribute>{
                {QInputMethodEvent::TextFormat,1,1,QVariant::fromValue(QTextFormat(marked))},
                {QInputMethodEvent::Cursor,end,1}};
        };
        QInputMethodEvent segment(composing,attributes(0));
        segment.setCommitString("[");
        QApplication::sendEvent(&e,&segment);
        if(!same("[ [",{{1,1},{3,3}},"IME commit once per caret")||
           preedit()!=composing)return false;
        const auto formatted=e.textCursor().block().layout()->formats();
        const int formatStart=e.textCursor().position()-e.textCursor().block().position()+1;
        if(std::none_of(formatted.cbegin(),formatted.cend(),[&](const auto &f){
            return f.start==formatStart&&f.length==1&&f.format.fontUnderline()&&
                   f.format.foreground().color()==marked.foreground().color();
        }))return false;
        auto imeCursorX=[&]{
            QInputMethodQueryEvent query(Qt::ImCursorRectangle);
            QApplication::sendEvent(&e,&query);
            return query.value(Qt::ImCursorRectangle).toRectF().x();
        };
        const auto leadingX=imeCursorX();
        const auto beforeCursor=e.historyJson()["nodes"].toArray().size();
        QInputMethodEvent cursorMove(composing,attributes(int(composing.size())));
        QApplication::sendEvent(&e,&cursorMove);
        if(preedit()!=composing||imeCursorX()<=leadingX||
           !same("[ [",{{1,1},{3,3}},"IME cursor stays transient")||
           e.historyJson()["nodes"].toArray().size()!=beforeCursor)return false;
        QInputMethodEvent finalSegment;finalSegment.setCommitString("]");
        QApplication::sendEvent(&e,&finalSegment);
        if(!preedit().isEmpty()||!same("[] []",{{2,2},{5,5}},"IME final commit clears old segment"))return false;
        QInputMethodEvent cancelSegment(QStringLiteral("discard"),{});
        QApplication::sendEvent(&e,&cancelSegment);
        if(preedit()!=QStringLiteral("discard"))return false;
        const auto beforeCancel=e.historyJson()["nodes"].toArray().size();
        QInputMethodEvent cancel;
        QApplication::sendEvent(&e,&cancel);
        if(!preedit().isEmpty()||!same("[] []",{{2,2},{5,5}},"cancel only preedit")||
           e.historyJson()["nodes"].toArray().size()!=beforeCancel)return false;
        // Selection offsets refer to the surrounding text after the native
        // primary commit, not to a preedit or shifted secondary insertion.
        reset("ab cd",{{5,5},{1,1}});
        const QList<QInputMethodEvent::Attribute> select{{QInputMethodEvent::Selection,2,2}};
        QInputMethodEvent selectionCommit(QString{},select);selectionCommit.setCommitString("X");
        QApplication::sendEvent(&e,&selectionCommit);
        if(!same("ab cdX",{{2,4},{1,1}},"IME commit-only selection is primary")||!preedit().isEmpty())return false;
#if QT_VERSION >= QT_VERSION_CHECK(6,12,0)
        reset("ab cd",{{5,5},{1,1}});
        QMimeData mime;mime.setText("X");
        auto selectionMime=select;
        selectionMime.append({QInputMethodEvent::MimeData,0,0,QVariant::fromValue(&mime)});
        QInputMethodEvent mimeCommit(QString{},selectionMime);mimeCommit.setCommitString("X");
        QApplication::sendEvent(&e,&mimeCommit);
        if(!same("ab cdX",{{2,4},{1,1}},"IME MIME selection bypasses multi-paste"))return false;
#endif
        reset("ab cd",{{5,5},{1,1}});
        const auto beforeReadOnly=e.historyJson()["nodes"].toArray().size();
        e.setReadOnly(true);
        QInputMethodEvent readOnly(composing,select);readOnly.setCommitString("Y");
        QApplication::sendEvent(&e,&readOnly);
        e.setReadOnly(false);
        if(!preedit().isEmpty()||!same("ab cd",{{5,5},{1,1}},"read-only IME is inert")||
           e.historyJson()["nodes"].toArray().size()!=beforeReadOnly)return false;
        reset(") x ",{{0,0},{4,4}});key(')');
        if(!same(") x )",{{1,1},{5,5}},"mixed skip and literal"))return false;
        reset("x ",{{2,2},{0,0}});key('(');
        if(!same("(x ()",{{4,4},{1,1}},"mixed pair and literal"))return false;
        reset(QStringLiteral("() e\u0301"),{{1,1},{5,5}});erase();
        if(!same(" ",{{0,0},{1,1}},"mixed paired and grapheme erase"))return false;
        e.undo();if(!same(QStringLiteral("() e\u0301"),{{1,1},{5,5}},"mixed erase original cursor undo"))return false;
        reset(QStringLiteral("é"),{{1,1}});key('(');
        if(!same(QStringLiteral("é()"),{{2,2}},"auto mate after Unicode"))return false;
        erase();
        if(!same(QStringLiteral("é"),{{1,1}},"erase pair after Unicode"))return false;
        e.undo();if(!same(QStringLiteral("é()"),{{2,2}},"Unicode pair undo"))return false;
        e.redo();if(!same(QStringLiteral("é"),{{1,1}},"Unicode pair redo"))return false;
        reset(QStringLiteral("😀[]界 ''😀"),{{7,7},{3,3}});erase();
        if(!same(QStringLiteral("😀界 😀"),{{4,4},{2,2}},"pairs beside Unicode scalars"))return false;
        reset(QStringLiteral("()\u0301"),{{1,1}});erase();
        if(!same(QStringLiteral(")\u0301"),{{0,0}},"preserve marked closer"))return false;
        reset(QStringLiteral("\u0600()"),{{2,2}});erase();
        if(!same(")",{{0,0}},"Unicode Prepend with opener deletes complete grapheme only"))return false;
        reset(QStringLiteral("()\u200d"),{{1,1}});erase();
        if(!same(QStringLiteral(")\u200d"),{{0,0}},"adjacent ZWJ keeps closing grapheme intact"))return false;
        reset(QStringLiteral("Ae\u0301"),{{3,3}});erase();
        if(!same("A",{{1,1}},"ordinary grapheme deletion"))return false;
        e.undo();if(!same(QStringLiteral("Ae\u0301"),{{3,3}},"ordinary erase restores original caret"))return false;
        reset("abc",{{0,3}});key('"');
        if(!same("\"abc\"",{{1,4}},"double quote wrap reselects content"))return false;
        reset("abc",{{3,0}});key('\'');
        if(!same("'abc'",{{4,1}},"single quote wrap retains direction"))return false;
        reset("abc",{{0,2},{1,3}});key('(');
        if(!same("(abc)",{{1,4}},"overlapping selections wrap once"))return false;
        // Raw secondary offsets intentionally bisect a surrogate pair;
        // overlap normalization must wrap once and retain the earliest
        // admitted secondary direction (test both orders independently).
        const auto splitSample=QStringLiteral("x a😀b z");
        reset(splitSample,{{8,8},{3,4},{5,4}});key('(');
        if(!same(QStringLiteral("x a(😀)b z()"),{{11,11},{4,6}},"split scalar wrap forward owner"))return false;
        e.undo();if(!same(splitSample,{{8,8},{3,4},{5,4}},"split wrap raw undo"))return false;
        e.redo();if(!same(QStringLiteral("x a(😀)b z()"),{{11,11},{4,6}},"split wrap redo"))return false;
        reset(splitSample,{{8,8},{5,4},{3,4}});key('(');
        if(!same(QStringLiteral("x a(😀)b z()"),{{11,11},{6,4}},"split scalar wrap reverse owner"))return false;
        reset(splitSample,{{8,8},{4,4}});key('(');
        if(!same(QStringLiteral("x a😀(b z()"),{{10,10},{6,6}},"split scalar caret snaps right"))return false;
        reset(splitSample,{{8,8},{3,4}});QInputMethodEvent scalarIme;scalarIme.setCommitString("(");
        QApplication::sendEvent(&e,&scalarIme);
        if(!same(QStringLiteral("x a(b z("),{{8,8},{4,4}},"split scalar IME literal"))return false;
        reset(splitSample,{{0,1},{3,4}});e.duplicate();
        if(e.toPlainText()!=QStringLiteral("xx a😀😀b z"))return false;
        reset("",{{0,0}});e.insertAll("(",true);
        if(!same("(",{{1,1}},"literal paste path"))return false;
        reset("",{{0,0}});QInputMethodEvent ime;ime.setCommitString("[");
        QApplication::sendEvent(&e,&ime);
        if(!same("[",{{1,1}},"IME commit is literal"))return false;
        reset("",{{0,0}});e.setReadOnly(true);key('{');erase();e.setReadOnly(false);
        if(!same("",{{0,0}},"read-only unchanged"))return false;
        fprintf(stderr,"PAIRED_DELIMITER PASS five pairs, skip, literal contexts, selection wrap, Unicode, multicursor, undo, paste/IME, read-only\n");
        return true;
    }
    bool smartReturnSmoke() {
        Editor e;e.resize(600,240);e.highlight->overrideLanguage="Plain Text";
        e.show();QApplication::processEvents();
        auto reset=[&](const QString &text,QList<Selection> ranges){
            e.setPlainText(text);e.selectMatches(std::move(ranges));
        };
        auto enter=[&](bool keypad=false){
            QKeyEvent event(QEvent::KeyPress,keypad?Qt::Key_Enter:Qt::Key_Return,
                            keypad?Qt::KeypadModifier:Qt::NoModifier,QStringLiteral("\r"));
            QApplication::sendEvent(&e,&event);
        };
        auto same=[&](const QString &text,int primary,const QList<int> &extra,const char *stage){
            const auto c=e.textCursor();
            bool ok=e.toPlainText()==text&&c.anchor()==primary&&c.position()==primary&&e.extra.size()==extra.size();
            for(qsizetype i=0;ok&&i<extra.size();++i)ok=e.extra[i].anchor==extra[i]&&e.extra[i].pos==extra[i];
            if(!ok)fprintf(stderr,"SMART_RETURN FAIL %s actual=%s primary=%d:%d extras=%lld\n",stage,
                e.toPlainText().toUtf8().constData(),c.anchor(),c.position(),(long long)e.extra.size());
            return ok;
        };
        reset("\t[]",{{2,2}});enter(true);
        if(!same("\t[\n\t\t\n\t]",5,{},"keypad pair indent"))return false;
        e.undo();if(!same("\t[]",2,{},"keypad undo original caret"))return false;
        e.redo();if(!same("\t[\n\t\t\n\t]",5,{},"keypad redo middle caret"))return false;
        reset("    word",{{8,8}});enter();
        if(!same("    word\n    ",13,{},"ordinary space indentation"))return false;
        reset("    {}\n\t[]",{{9,9},{5,5}});enter();
        if(!same("    {\n        \n    }\n\t[\n\t\t\n\t]",26,{14},"different indent/caret per cursor"))return false;
        e.undo();if(!same("    {}\n\t[]",9,{5},"multi undo original cursors"))return false;
        reset("    {}",{{5,6}});enter();
        if(!same("    {\n    ",10,{},"selection replacement is not pair expansion"))return false;
        reset("\t[]",{{2,2}});e.insertAll("\n",true);
        if(!same("\t[\n]",3,{},"literal paste newline"))return false;
        reset("\t[]",{{2,2}});e.setReadOnly(true);enter();enter(true);e.setReadOnly(false);
        if(!same("\t[]",2,{},"read-only unchanged"))return false;
        fprintf(stderr,"SMART_RETURN PASS keypad, indent, distinct cursors, selection, undo/redo, literal paste, read-only\n");
        return true;
    }
    bool repeatedSelectionSmoke() {
        Editor e;e.resize(600,240);e.highlight->overrideLanguage="Plain Text";
        e.show();QApplication::processEvents();
        auto reset=[&](const QString &text,QList<Selection> ranges){
            e.setPlainText(text);e.selectMatches(std::move(ranges));
        };
        auto chord=[&](int key){
            QKeyEvent event(QEvent::KeyPress,key,Qt::ControlModifier);
            QApplication::sendEvent(&e,&event);
        };
        auto same=[&](const QString &text,const QList<Selection> &ranges,const char *stage){
            const auto c=e.textCursor();
            bool ok=e.toPlainText()==text&&!ranges.isEmpty()&&c.anchor()==ranges[0].anchor&&c.position()==ranges[0].pos
                 && e.extra.size()==ranges.size()-1;
            for(qsizetype i=0;ok&&i<e.extra.size();++i)
                ok=e.extra[i].anchor==ranges[i+1].anchor&&e.extra[i].pos==ranges[i+1].pos;
            if(!ok)fprintf(stderr,"REPEAT_SELECTION FAIL %s primary=%d:%d extras=%lld\n",stage,c.anchor(),c.position(),(long long)e.extra.size());
            return ok;
        };
        reset("one two one",{{1,1}});chord(Qt::Key_D);
        if(!same("one two one",{{0,3}},"first word only"))return false;
        chord(Qt::Key_D);if(!same("one two one",{{0,3},{8,11}},"next occurrence"))return false;
        reset("aaaa",{{0,2}});chord(Qt::Key_D);
        if(!same("aaaa",{{0,2},{2,4}},"adjacent allowed"))return false;
        chord(Qt::Key_D);if(!same("aaaa",{{0,2},{2,4}},"wrapped overlap rejected"))return false;
        reset(QStringLiteral("😀😀😀"),{{4,2}});chord(Qt::Key_D);chord(Qt::Key_D);
        if(!same(QStringLiteral("😀😀😀"),{{4,2},{4,6},{0,2}},"UTF16 reversed and wrapped"))return false;
        reset("one\ntwo\nthree",{{1,1}});chord(Qt::Key_L);
        if(!same("one\ntwo\nthree",{{0,4}},"first logical line"))return false;
        chord(Qt::Key_L);if(!same("one\ntwo\nthree",{{0,8}},"repeat extends next line"))return false;
        chord(Qt::Key_L);chord(Qt::Key_L);
        if(!same("one\ntwo\nthree",{{0,13}},"EOF stops"))return false;
        reset("one\ntwo\nthree",{{5,5}});auto clip=e.clipboardData(false);
        if(!clip||clip->text()!="two\n"||clip->data(Editor::linewiseMime)!="1")return false;
        fprintf(stderr,"REPEAT_SELECTION PASS first word, adjacent, overlap rejection, UTF16 wrap, repeated logical line, unchanged line clipboard\n");
        return true;
    }
    bool menuNavigationSmoke() {
        if(!activateForInput())return false;
        add({},QStringLiteral("first line\nsecond line"),QStringLiteral("Menu alpha"));
        add({},QStringLiteral("third line\nfourth line"),QStringLiteral("Menu beta"));
        auto *last=current().editor;
        auto chord=[](QWidget *target,int key,Qt::KeyboardModifiers mods){
            QKeyEvent press(QEvent::KeyPress,key,mods);
            QApplication::sendEvent(target,&press);
            QKeyEvent release(QEvent::KeyRelease,key,mods);
            QApplication::sendEvent(target,&release);
            QApplication::processEvents();
        };
        auto fail=[](const char *why){fprintf(stderr,"MENU_NAV FAIL %s\n",why);return false;};
        if(menuBar()->isVisible())return fail("Alt menu initially hidden");
        QKeyEvent altPress(QEvent::KeyPress,Qt::Key_Alt,Qt::AltModifier),altRelease(QEvent::KeyRelease,Qt::Key_Alt,Qt::NoModifier);
        QApplication::sendEvent(last,&altPress);QApplication::sendEvent(last,&altRelease);
        if(!menuBar()->isVisible())return fail("Alt reveal");
        QStringList groups,all;QSet<QString> hiddenFromMain{"Go to byte offset...","Edit current page","Next page","Previous page","Next buffer","Previous buffer"};
        auto walk=[&](auto &&self,QMenu *m)->bool{
            if(smallthingz::detail::menuShortcutAdmission(m)!=smallthingz::detail::MenuShortcutAdmission::All)return false;
            for(auto *a:m->actions()){
                if(a->isSeparator())continue;
                if(a->menu()){if(!self(self,a->menu()))return false;continue;}
                if(hiddenFromMain.contains(a->text())||all.contains(a->text()))return false;
                all.append(a->text());
            }
            return true;
        };
        for(auto *group:menuBar()->actions()){
            auto name=group->text();name.remove('&');groups.append(name);
            if(!group->menu()||!walk(walk,group->menu()))return fail("duplicate or context-only command in generic menu");
            int visible=0;
            for(auto *a:group->menu()->actions())if(!a->isSeparator()){
                ++visible;
                if(QStringList{"Add cursor above","Add cursor below","Indent","Unindent"}.contains(a->text()))
                    return fail("specialized command in generic group");
            }
            if(visible>9)return fail("overfull generic menu");
        }
        if(groups!=QStringList{"File","Edit","Selection","Search","View"}||!all.contains("Go to line...")||!all.contains("Edit history")||!all.contains("Document info"))return fail("expected concise groups");
        if(pageEditAction->isEnabled()||pageNextAction->isEnabled()||pagePreviousAction->isEnabled()||pageOffsetAction->isEnabled())return fail("ordinary document mapped shortcuts enabled");
        QApplication::sendEvent(last,&altPress);QApplication::sendEvent(last,&altRelease);
        if(menuBar()->isVisible())return fail("Alt hide");
        const int n=docs.size();
        if(stack->currentIndex()!=n-1)return fail("last buffer setup");
        chord(last,Qt::Key_Tab,Qt::ControlModifier);
        if(stack->currentIndex()!=0||tabs->currentIndex()!=0)return fail("forward wrap");
        QCoreApplication::postEvent(last,new QKeyEvent(QEvent::KeyPress,Qt::Key_Tab,Qt::ControlModifier));
        QCoreApplication::sendPostedEvents(last,QEvent::KeyPress);
        if(stack->currentIndex()!=0)return fail("queued key from hidden buffer cycled active buffer");
        chord(current().editor,Qt::Key_Backtab,Qt::ControlModifier|Qt::ShiftModifier);
        if(stack->currentIndex()!=n-1||current().editor!=last)return fail("reverse Backtab wrap");
        chord(last,Qt::Key_Tab,Qt::ControlModifier|Qt::ShiftModifier);
        if(stack->currentIndex()!=n-2)return fail("reverse Tab wrap");
        chord(current().editor,Qt::Key_Tab,Qt::ControlModifier);
        if(current().editor!=last)return fail("forward buffer selection");
        const auto original=last->toPlainText();
        last->moveCursor(QTextCursor::Start);last->setFocus();
        chord(last,Qt::Key_BracketRight,Qt::ControlModifier);
        if(last->toPlainText()==original)return fail("editor indent shortcut");
        chord(last,Qt::Key_Z,Qt::ControlModifier);
        if(last->toPlainText()!=original)return fail("editor undo after indentation");
        findReplace(true);findField->setText("query");
        auto before=last->toPlainText();const auto beforeExtra=last->extra.size();
        findField->setSelection(1,3);
        const auto findPosition=findField->cursorPosition();
        auto findFocusIntact=[&]{
            return QApplication::focusWidget()==findField&&findField->selectionStart()==1&&
                findField->selectedText()=="uer"&&findField->cursorPosition()==findPosition;
        };
        if(!findFocusIntact())return fail("find focus setup");
        QKeyEvent findAltPress(QEvent::KeyPress,Qt::Key_Alt,Qt::AltModifier);
        QKeyEvent findAltRelease(QEvent::KeyRelease,Qt::Key_Alt,Qt::NoModifier);
        auto toggleFindMenu=[&]{
            QApplication::sendEvent(findField,&findAltPress);
            QApplication::sendEvent(findField,&findAltRelease);
            QApplication::processEvents();
        };
        toggleFindMenu();
        if(!menuBar()->isVisible()||!findFocusIntact())return fail("Alt reveal stole find focus/selection");
        toggleFindMenu();
        if(menuBar()->isVisible()||!findFocusIntact())return fail("Alt hide stole find focus/selection");
        QKeyEvent typed(QEvent::KeyPress,Qt::Key_X,Qt::NoModifier,"x");
        QApplication::sendEvent(QApplication::focusWidget(),&typed);
        if(findField->text()!="qxy"||findField->cursorPosition()!=2||findField->hasSelectedText()||
           last->toPlainText()!=before)return fail("typing after Alt escaped find field");
        // Qt may consume a chord as a Shortcut event before the next
        // KeyPress. It must cancel the bare-Alt gesture without suppressing
        // that native shortcut or menu mnemonic.
        toggleFindMenu();
        int shortcuts=0;
        QShortcut testShortcut(QKeySequence("Alt+F3"),findField);
        testShortcut.setContext(Qt::WidgetShortcut);
        connect(&testShortcut,&QShortcut::activated,this,[&]{++shortcuts;});
        auto altWith=[&](int key){
            QKeyEvent ap(QEvent::KeyPress,Qt::Key_Alt,Qt::AltModifier);
            QKeyEvent press(QEvent::KeyPress,key,Qt::AltModifier);
            QKeyEvent release(QEvent::KeyRelease,key,Qt::AltModifier);
            QKeyEvent ar(QEvent::KeyRelease,Qt::Key_Alt,Qt::NoModifier);
            QApplication::sendEvent(findField,&ap);
            QApplication::sendEvent(findField,&press);
            QApplication::sendEvent(findField,&release);
            QApplication::sendEvent(findField,&ar);
            QApplication::processEvents();
        };
        altWith(Qt::Key_F3);
        if(shortcuts!=1||!menuBar()->isVisible()||QApplication::focusWidget()!=findField)
            return fail("Alt chord consumed or toggled menu");
        auto *fileMenu=menuBar()->actions().first()->menu();
        altWith(Qt::Key_F);
        if(!fileMenu||!fileMenu->isVisible()||!menuBar()->isVisible())
            return fail("Alt File mnemonic did not open native menu");
        chord(fileMenu,Qt::Key_Down,Qt::NoModifier);
        if(!fileMenu->activeAction())return fail("native menu keyboard navigation");
        chord(fileMenu,Qt::Key_Escape,Qt::NoModifier);
        if(fileMenu->isVisible())return fail("native menu keyboard dismissal");
        menuBar()->setFocus();
        if(QApplication::focusWidget()!=menuBar())return fail("menu focus setup");
        QKeyEvent menuAltPress(QEvent::KeyPress,Qt::Key_Alt,Qt::AltModifier);
        QKeyEvent menuAltRelease(QEvent::KeyRelease,Qt::Key_Alt,Qt::NoModifier);
        QApplication::sendEvent(menuBar(),&menuAltPress);
        QApplication::sendEvent(menuBar(),&menuAltRelease);
        QApplication::processEvents();
        if(menuBar()->isVisible()||QApplication::focusWidget()!=last)
            return fail("hiding focused menu did not restore editor");
        findField->setFocus();
        findField->setText("query");
        for(auto key:{Qt::Key_BracketRight,Qt::Key_BracketLeft,Qt::Key_D,Qt::Key_L})chord(findField,key,Qt::ControlModifier);
        chord(findField,Qt::Key_D,Qt::ControlModifier|Qt::ShiftModifier);
        chord(findField,Qt::Key_Up,Qt::ControlModifier|Qt::AltModifier);
        if(last->toPlainText()!=before||last->extra.size()!=beforeExtra)return fail("search field stole document editor mutation");
        chord(findField,Qt::Key_Tab,Qt::ControlModifier);
        if(stack->currentIndex()!=0)return fail("Ctrl+Tab from search field");
        closeSearch();
        // Exercise actual mapped-page load and contextual commands with a
        // small synthetic file; no arbitrary 33MiB disk write is necessary.
        QTemporaryFile f;if(!f.open())return fail("mapped fixture file");
        const QByteArray text=QByteArray("mapped line\n").repeated(50000);
        if(f.write(text)!=text.size()||!f.flush())return fail("mapped fixture write");
        openLarge(f.fileName());QApplication::processEvents();
        auto &mapped=current();
        if(!mapped.largeSize||!pageEditAction->isEnabled()||!pageNextAction->isEnabled()||pagePreviousAction->isEnabled()||!pageOffsetAction->isEnabled())return fail("first mapped page context");
        documentInfo();QApplication::processEvents();
        auto *info=findChild<QMenu*>("documentInfo");
        if(!info)return fail("mapped Document info popup");
        const auto actions=info->actions();
        const bool context=smallthingz::detail::menuShortcutAdmission(info)==smallthingz::detail::MenuShortcutAdmission::Context&&
            actions.contains(pageEditAction)&&actions.contains(pageNextAction)&&actions.contains(pagePreviousAction)&&actions.contains(pageOffsetAction);
        info->close();QApplication::processEvents();
        if(!context)return fail("mapped page actions absent from context");
        pageNextAction->trigger();
        if(mapped.offset<=0||!pagePreviousAction->isEnabled())return fail("mapped next page operation");
        pagePreviousAction->trigger();
        if(mapped.offset!=0||pagePreviousAction->isEnabled())return fail("mapped previous page operation");
        pageEditAction->trigger();
        if(mapped.editor->isReadOnly()||pageEditAction->isEnabled())return fail("mapped editing action state");
        tabs->setCurrentIndex(0);QApplication::processEvents();
        if(pageEditAction->isEnabled()||pageNextAction->isEnabled()||pagePreviousAction->isEnabled()||pageOffsetAction->isEnabled())return fail("mapped action leakage into normal buffer");
        fprintf(stderr,"MENU_NAV PASS five concise groups, Alt/find focus/selection, native Alt chord and menu navigation, buffer wrap, scoped edit keys, contextual mapped page actions\n");
        return true;
    }
    bool layoutEdgeSmoke() {
        add({},QStringLiteral("one two three\n").repeated(300),QStringLiteral("A long scratch buffer — name"),false);
        show();QApplication::processEvents();
        auto *editor=current().editor;
        for(int i=0;i<60;++i){auto cursor=editor->textCursor();cursor.movePosition(QTextCursor::End);cursor.insertText(QStringLiteral("x"));editor->setTextCursor(cursor);QApplication::processEvents();}
        findReplace(true);
        // Empty pattern makes these layout checks independent of asynchronous
        // search throughput. Every real widget must retain accessible bounds.
        findField->clear();replaceField->setText("replacement");
        int failed=0;
        auto check=[&](bool ok,const char *what,QSize requested){
            fprintf(stderr,"LAYOUT_EDGE %s %dx%d actual=%dx%d %s\n",ok?"PASS":"FAIL",
                    requested.width(),requested.height(),width(),height(),what);failed+=!ok;
        };
        auto settle=[](){for(int i=0;i<3;++i)QApplication::processEvents();};
        auto inside=[](QWidget *w,QWidget *parent){
            const QRect bounds(w->mapTo(parent,QPoint()),w->size());
            return parent->rect().contains(bounds)&&w->width()>=w->minimumSizeHint().width()&&w->height()>=w->minimumSizeHint().height();
        };
        auto verifySearch=[&](QSize requested){
            QList<QWidget*> controls;
            for(auto *w:searchPanel->findChildren<QWidget*>())
                if(w->isVisible()&&(qobject_cast<QCheckBox*>(w)||qobject_cast<QPushButton*>(w)||qobject_cast<QLineEdit*>(w)))
                    controls.append(w);
            bool fit=controls.size()>=10;
            for(int i=0;i<controls.size();++i){
                auto *a=controls[i];fit&=inside(a,searchPanel);
                const QRect r(a->mapTo(searchPanel,QPoint()),a->size());
                for(int j=i+1;j<controls.size();++j){
                    auto *b=controls[j];fit&=!r.intersects(QRect(b->mapTo(searchPanel,QPoint()),b->size()));
                }
            }
            check(fit,"all find/replace controls fit without overlap",requested);
            check(inside(searchPanel,centralWidget())&&editor->scrollHost->height()>0,"editor and find panel within window",requested);
        };
        for(const QSize requested:{QSize(900,650),QSize(360,540),QSize(360,950),QSize(1200,240),QSize(600,650),QSize(360,540),QSize(900,650)}){
            resize(requested);settle();
            check(width()<=requested.width()+2&&height()<=requested.height()+2,"find bar does not impose desktop-width window",requested);
            verifySearch(requested);
        }
        // Mirror the same responsive layout under RTL without recreating
        // either line edit or losing their input.
        const auto oldDirection=searchPanel->layoutDirection();auto *findIdentity=findField,*replaceIdentity=replaceField;
        searchPanel->setLayoutDirection(Qt::RightToLeft);resize(360,540);settle();verifySearch(QSize(360,540));
        check(findField==findIdentity&&replaceField==replaceIdentity&&replaceField->text()==QStringLiteral("replacement"),"RTL retains native search fields",QSize(360,540));
        searchPanel->setLayoutDirection(oldDirection);resize(900,650);settle();
        historyPanel->show();settle();
        auto *graph=historyGraph;
        for(const QSize requested:{QSize(640,500),QSize(1250,240),QSize(500,850),QSize(900,650),QSize(540,420)}){
            resize(requested);resizeDocks({historyPanel},{requested.width()/2},Qt::Horizontal);settle();
            check(width()<=requested.width()+2&&height()<=requested.height()+2,"dock and editor narrow/short geometry",requested);
            verifySearch(requested);
            auto *v=graph->verticalScrollBar(),*h=graph->horizontalScrollBar();
            check(graph->viewport()->width()>0&&graph->viewport()->height()>0&&v->pageStep()==graph->viewport()->height()&&h->pageStep()==graph->viewport()->width(),"graph scrollbar page and viewport agreement",requested);
            v->setValue(v->maximum());h->setValue(h->maximum());settle();
            const int last=int(graph->count())-1;
            if(last>=0){const QPointF pt=graph->viewportPoint(last);check(pt.y()>=0&&pt.y()<graph->viewport()->height(),"last revision visible at scroll maximum",requested);}
        }
        historyPanel->hide();closeSearch();resize(900,650);settle();
        notify(QStringLiteral("A deliberately long notification that must stay in the window when it is resized, without changing its text or creating new notifications."),60000);
        settle();resize(340,500);settle();
        check(notice->isVisible()&&rect().contains(notice->geometry()),"notice remains in bounds after resize",QSize(340,500));
        noticeTimer.stop();notice->hide();
        resize(900,650);settle();
        check(editor->toPlainText().endsWith(QString(60,'x')),"document unchanged by repeated layout changes",QSize(900,650));
        return failed==0;
    }
    bool tabLifetimeSmoke() {
        show(); activateWindow(); QApplication::processEvents();
        int failures=0;
        auto check=[&](bool ok,const char *name){fprintf(stderr,"TAB_LIFETIME %s %s\n",ok?"PASS":"FAIL",name);failures+=!ok;};
        auto postKey=[](Editor *target,QEvent::Type type,int key,Qt::KeyboardModifiers mods) {
            QCoreApplication::postEvent(target,new QKeyEvent(type,key,mods));
        };
        auto replacement=[&](QString name="Replacement"){
            add({}, "replacement text",name,false);
            return persist();
        };
        // Window-level QAction receives shortcuts from an Editor that has
        // already left the workspace, but still exists until DeferredDelete.
        add({}, "retired key", "Retired key",false);
        QPointer<Editor> old=current().editor;
        postKey(old,QEvent::KeyPress,Qt::Key_W,Qt::ControlModifier);
        closeDoc();
        if(!replacement()||!old)return false;
        QPointer<Editor> next=current().editor;
        int count=docs.size();
        QCoreApplication::sendPostedEvents(old,QEvent::KeyPress);
        const bool staleClose=!(current().editor==next&&docs.size()==count);
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);
        add({}, "live key","Live key",false);
        auto *keyControl=current().editor;
        const int keyCount=docs.size();
        postKey(keyControl,QEvent::KeyPress,Qt::Key_W,Qt::ControlModifier);
        QCoreApplication::sendPostedEvents(keyControl,QEvent::KeyPress);
        const bool liveClose=docs.size()==keyCount-1&&current().editor!=keyControl;
        if(liveClose||staleClose)check(!staleClose,"queued close shortcut");
        else fprintf(stderr,"TAB_LIFETIME SKIP queued close shortcut (no live Qt shortcut delivery)\n");
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);

        // App-wide Alt event filter must ignore old widget IDs as well.
        add({}, "retired alt", "Retired alt",false);
        old=current().editor;
        postKey(old,QEvent::KeyPress,Qt::Key_Alt,Qt::AltModifier);
        postKey(old,QEvent::KeyRelease,Qt::Key_Alt,Qt::NoModifier);
        closeDoc();
        if(!replacement()||!old)return false;
        const bool beforeMenu=menuVisible;
        QCoreApplication::sendPostedEvents(old,QEvent::KeyPress);
        QCoreApplication::sendPostedEvents(old,QEvent::KeyRelease);
        check(menuVisible==beforeMenu,"queued Alt toggle");
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);
        // Positive live shortcut on active editor; offscreen platforms
        // without an active window cannot meaningfully exercise Alt.
        if(isActiveWindow()){
            const bool before=menuVisible;
            postKey(current().editor,QEvent::KeyPress,Qt::Key_Alt,Qt::AltModifier);
            postKey(current().editor,QEvent::KeyRelease,Qt::Key_Alt,Qt::NoModifier);
            QCoreApplication::sendPostedEvents(current().editor,QEvent::KeyPress);
            QCoreApplication::sendPostedEvents(current().editor,QEvent::KeyRelease);
            check(menuVisible!=before,"live Alt toggle");
            menuVisible=before;menuBar()->setVisible(before);altPressed=false;
        }else fprintf(stderr,"TAB_LIFETIME SKIP live Alt (inactive offscreen window)\n");

        // Positive completer control proves ordinary activated() is live.
        add({}, "prefix","Live completion",false);
        auto *live=current().editor;
        live->moveCursor(QTextCursor::End);
        QMetaObject::invokeMethod(live->completer,[live]{
            live->completer->activated(QStringLiteral("expanded"));
        },Qt::QueuedConnection);
        QCoreApplication::sendPostedEvents(live->completer,QEvent::MetaCall);
        check(live->toPlainText()=="expanded","live completer");
        if(!persist())return false;

        // Queue identical native completer signal to an old clean tab.
        add({}, "retired","Retired completion",false);
        old=current().editor;old->moveCursor(QTextCursor::End);
        QMetaObject::invokeMethod(old->completer,[old]{
            if(old)old->completer->activated(QStringLiteral("late"));
        },Qt::QueuedConnection);
        closeDoc();
        if(!replacement()||!old)return false;
        next=current().editor;
        if(timer.isActive()||contentPending)return false;
        QCoreApplication::sendPostedEvents(old->completer,QEvent::MetaCall);
        check(old->toPlainText()=="retired"&&!timer.isActive()&&!contentPending&&
              current().editor==next&&next->toPlainText()=="replacement text","queued completer/extra checkpoint");
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);
        // A top-level completer popup must not leak a late Alt event into the
        // replacement window, and old scrollbar frame timers must stop.
        add({}, "alphabet alphanumeric al","Retired popup",false);
        old=current().editor;old->moveCursor(QTextCursor::End);old->suggest();
        QPointer<QAbstractItemView> popup=old->completer->popup();
        auto *frame=old->displayVerticalBar()->findChild<QTimer*>("mytedScrollFrame");
        if(!frame||!popup)return false;
        frame->start(1000);
        QCoreApplication::postEvent(popup,new QKeyEvent(QEvent::KeyPress,Qt::Key_Alt,Qt::AltModifier));
        QCoreApplication::postEvent(popup,new QKeyEvent(QEvent::KeyRelease,Qt::Key_Alt,Qt::NoModifier));
        const bool menuBeforePopup=menuVisible;
        closeDoc();if(!replacement()||!old)return false;
        check(old->retired()&&!frame->isActive()&&(!popup||!popup->isVisible()),"retired completion popup and frame timer");
        if(popup){
            QCoreApplication::sendPostedEvents(popup,QEvent::KeyPress);
            QCoreApplication::sendPostedEvents(popup,QEvent::KeyRelease);
        }
        check(menuVisible==menuBeforePopup,"retired top-level completion input");
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);

        // Actual fileDrop callback queued with a context-bound Qt MetaCall.
        // This avoids depending on desktop DnD seat setup in offscreen Qt.
        QTemporaryFile fixture;
        if(!fixture.open()||fixture.write("drop fixture")!=12||!fixture.flush())return false;
        const QStringList paths{fixture.fileName()};
        add({}, "retired drop","Retired drop",false); old=current().editor;
        QMetaObject::invokeMethod(old,[old,paths]{if(old&&old->fileDrop)old->fileDrop(paths);},Qt::QueuedConnection);
        closeDoc();
        if(!replacement()||!old)return false;
        next=current().editor;count=docs.size();
        QCoreApplication::sendPostedEvents(old,QEvent::MetaCall);
        check(current().editor==next&&docs.size()==count,"queued old file drop");
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);
        // Live drop remains usable; close any stale-opened fixture first.
        for(int i=0;i<docs.size();++i)if(docs[i].path==fixture.fileName()){
            stack->setCurrentIndex(i);closeDoc();break;
        }
        if(!replacement())return false;
        live=current().editor;
        QMetaObject::invokeMethod(live,[live,paths]{if(live->fileDrop)live->fileDrop(paths);},Qt::QueuedConnection);
        QCoreApplication::sendPostedEvents(live,QEvent::MetaCall);
        check(current().path==fixture.fileName()&&current().editor->toPlainText()=="drop fixture","live file drop");

        // A search result from a retired tab must not project onto another.
        add({}, "hit hit hit","Retired search",false);
        searchPanel->show();findField->setText("hit");
        countSearch();counter.waitForFinished();
        old=current().editor;closeDoc();
        add({}, "hit","Replacement search",false);
        QCoreApplication::processEvents();
        check(searchMessage->text()!="3 matches","retired search result ignored");
        countSearch();
        QElapsedTimer timeout;timeout.start();
        while(searchMessage->text()!="1 matches"&&timeout.elapsed()<2000){
            QApplication::processEvents();QThread::msleep(5);
        }
        check(searchMessage->text()=="1 matches","live replacement search result");
        closeSearch();

        // Stale rename uses a QLineEdit parented to tabs, not to the Editor.
        // Before old object destruction the stale signal must never rename a
        // replacement. An address-reuse ABA is allocator-dependent; avoid
        // claiming it is reproduced solely from a surviving overlay.
        add({}, "retired rename","Retired rename",false);
        old=current().editor;beginRename(stack->currentIndex());
        auto fields=tabs->findChildren<QLineEdit*>();
        if(fields.isEmpty())return false;
        QPointer<QLineEdit> field=fields.last();field->setText("late name");
        closeDoc();if(!replacement("Replacement rename"))return false;
        next=current().editor;
        const auto name=current().name;
        if(field)field->returnPressed();
        check(current().editor==next&&current().name==name,"queued rename stable owner");
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);
        // Exercise real allocator reuse when it occurs; the tab-owned line
        // edit can survive its originating Editor because deleteLater is
        // delivered only to that Editor below. No artificial pointer forging.
        add({}, "aba rename","ABA retired",false);
        old=current().editor;const auto address=reinterpret_cast<quintptr>(old.data());
        beginRename(stack->currentIndex());
        fields=tabs->findChildren<QLineEdit*>();
        if(fields.isEmpty())return false;
        field=fields.last();field->setText("late ABA name");
        closeDoc();
        QCoreApplication::sendPostedEvents(old->scrollHost,QEvent::DeferredDelete);
        if(old||!replacement("ABA replacement"))return false;
        const auto replacementAddress=reinterpret_cast<quintptr>(current().editor);
        if(field&&address==replacementAddress){
            const auto liveName=current().name;field->returnPressed();
            check(current().name==liveName,"rename ABA on actual allocator reuse");
        }else fprintf(stderr,"TAB_LIFETIME SKIP rename ABA (no allocator reuse or field retired)\n");
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);
        // Native overlay replacement/cancellation invalidates ownership even
        // if the originating Editor itself is still a live workspace tab.
        add({}, "live scratch","Live rename",false);
        beginRename(stack->currentIndex());
        fields=tabs->findChildren<QLineEdit*>();
        if(fields.isEmpty())return false;
        auto *first=fields.last();first->setText("superseded name");
        beginRename(stack->currentIndex());
        fields=tabs->findChildren<QLineEdit*>();
        if(fields.isEmpty()||fields.last()==first)return false;
        auto *second=fields.last();second->setText("live rename accepted");
        const auto initialName=current().name;
        first->returnPressed();
        check(current().name==initialName,"superseded rename is inert");
        second->returnPressed();
        check(current().name=="live rename accepted","live rename accepted");
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);

        beginRename(stack->currentIndex());
        fields=tabs->findChildren<QLineEdit*>();
        if(fields.isEmpty())return false;
        field=fields.last();field->setText("canceled name");
        auto *cancel=field->findChild<QShortcut*>();
        if(!cancel)return false;
        cancel->activated();
        if(field)field->returnPressed();
        check(current().name=="live rename accepted","canceled rename is inert");
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);

        // A tab context menu is a nested event loop; retiring its owner must
        // dismiss the menu synchronously rather than leave a stale row-index
        // rename action targeting the new tab.
        add({}, "context scratch","Context owner",false);
        const auto pt=tabs->tabRect(stack->currentIndex()).center();
        bool menuSeen=false,menuSurvives=false;
        QTimer::singleShot(0,this,[&] {
            QPointer<QMenu> menu;
            for(auto *widget:QApplication::topLevelWidgets())
                if(auto *m=qobject_cast<QMenu*>(widget);m&&m->isVisible())menu=m;
            if(!menu)return;
            menuSeen=smallthingz::detail::menuShortcutAdmission(menu.data())==smallthingz::detail::MenuShortcutAdmission::Context;
            closeDoc();replacement("Context replacement");
            menuSurvives=menu&&menu->isVisible();
            if(menu&&menu->isVisible())menu->close();
        });
        tabs->customContextMenuRequested(pt);
        check(menuSeen&&!menuSurvives&&current().name=="Context replacement","nested rename menu dismissed with owner");
        QCoreApplication::sendPostedEvents(nullptr,QEvent::DeferredDelete);
        fprintf(stderr,"TAB_LIFETIME RESULT failures=%d\n",failures);
        return failures==0;
    }
    bool dialogSmoke() {
        show();
        return confirmClose(true) == 1;
    }
    bool secondaryDialogSmoke(){
        show();
        auto larger=font();larger.setPointSizeF(qMax(16.,larger.pointSizeF()*1.5));setFont(larger);
        add({},"draft",QStringLiteral("a very long document name ").repeated(16),true);
        if(confirmClose(true)!=1||confirmClose(false,Keep)!=Keep||
           confirmClose(false,QMessageBox::Save)!=QMessageBox::Save||
           confirmClose(false,QMessageBox::Cancel)!=QMessageBox::Cancel)return false;
        const QJsonArray rows{QJsonObject{{"name","same.txt"},{"path","/synthetic/first/same.txt"}},
                              QJsonObject{{"name","same.txt"},{"path","/synthetic/second/same.txt"}},
                              QJsonObject{{"name","Draft"},{"path",""}}};
        bool sane=false;
        QTimer::singleShot(0,this,[&]{
            auto *d=findChild<QDialog*>("closedBuffersDialog");
            if(!d)return;
            auto *list=d->findChild<QTreeWidget*>("closedBuffersList");
            auto *box=d->findChild<QDialogButtonBox*>();
            QPushButton *open=nullptr;
            if(box)for(auto *button:box->buttons())if(box->buttonRole(button)==QDialogButtonBox::AcceptRole)
                open=qobject_cast<QPushButton*>(button);
            if(!list||!open||list->topLevelItemCount()!=3){d->reject();return;}
            sane=list->currentItem()==list->topLevelItem(2)&&open->isEnabled()&&
                list->topLevelItem(0)->text(1)=="/synthetic/first/same.txt"&&
                list->topLevelItem(1)->text(1)=="/synthetic/second/same.txt";
            list->clearSelection();sane&=!open->isEnabled();
            list->setCurrentItem(list->topLevelItem(0),0,QItemSelectionModel::ClearAndSelect);
            sane&=open->isEnabled();d->accept();
        });
        const int selected=chooseClosedBuffer(rows);
        return sane&&selected==0&&chooseClosedBuffer({})==-1;
    }
    void crashFixture() {
        add({}, "unsaved recovery", "Crash draft", true);
        persist();
        current().editor->moveCursor(QTextCursor::End);
        current().editor->insertPlainText(" fixture");
        show();
    }
    bool refreshFixture() {
        for (auto &d : docs)
            if (d.name == "refresh.txt" && d.editor->toPlainText() == "new disk text" &&
                !d.editor->document()->isModified())
                return true;
        return false;
    }
    bool recoveryFixture() {
        for (auto &d : docs)
            if (d.name == "Crash draft" && d.editor->toPlainText() == "unsaved recovery fixture" &&
                d.editor->document()->isModified())
                return true;
        return false;
    }
    bool sparseEditSmoke() {
        QTemporaryFile f;
        if (!f.open() || !f.resize(3LL * 1024 * 1024 * 1024))
            return false;
        qint64 at = 2LL * 1024 * 1024 * 1024;
        f.seek(at);
        QByteArray text(pageBytes, 'a');
        if (f.write(text) != text.size())
            return false;
        f.flush();
        openPath(f.fileName());
        auto &d = current();
        if (!loadPage(d, at) || !enablePageEdit(d))
            return false;
        d.editor->moveCursor(QTextCursor::Start);
        d.editor->insertPlainText("XYZ");
        if (!saveMapped(d))
            return false;
        QFile check(d.path);
        return check.open(QIODevice::ReadOnly) && check.size() == 3LL * 1024 * 1024 * 1024 + 3 &&
               check.seek(at) && check.read(5) == "XYZaa";
    }
    bool searchCountCoalescingSmoke() {
        show();QApplication::processEvents();
        // An empty query is a known constant even on a multi-megabyte
        // document; the former countSearch synchronously launched a worker
        // and copied its full UTF-16 text before returning.
        add({},QString("alpha beta gamma\n").repeated(230000),"empty search fixture");
        findField->clear();findReplace();QApplication::processEvents();
        const auto noJobVersion=countingVersion;
        if(counting||countPending||searchTimer->isActive()||searchMessage->text()!="0 matches")return false;
        current().editor->moveCursor(QTextCursor::End);current().editor->insertPlainText("x");
        QApplication::processEvents();QThread::msleep(120);QApplication::processEvents();
        if(counting||countPending||searchTimer->isActive()||countingVersion!=noJobVersion)return false;

        add({},"one two one three one","coalescing fixture");
        findField->setText("two");cancelSearchCount();
        // Deterministic blocked worker: do not rely on CPU speed or a
        // pathological regex. The real QFutureWatcher completion path runs.
        auto gate=std::make_shared<QSemaphore>();
        counting=true;countingVersion=queryVersion;
        counter.setFuture(QtConcurrent::run([gate]{gate->acquire();SearchResult r;r.count=99;return r;}));
        countSearch();
        findField->setText("one");countSearch();
        const auto deferredVersion=queryVersion;
        bool parked=counting&&countPending&&!searchTimer->isActive();
        QThread::msleep(220);QApplication::processEvents();
        parked=parked&&queryVersion==deferredVersion&&countPending&&!searchTimer->isActive();
        gate->release();
        if(!parked)return false;
        auto settle=[&](const QString &expected){
            QElapsedTimer clock;clock.start();
            while((counting||countPending||searchTimer->isActive()||searchMessage->text()!=expected)&&clock.elapsed()<3000){
                QApplication::processEvents();QThread::msleep(2);
            }
            return !counting&&!countPending&&!searchTimer->isActive()&&searchMessage->text()==expected;
        };
        if(!settle("3 matches")||countingVersion!=deferredVersion+1)return false;

        // Actual hidden window, not merely focus loss. Preserve latest
        // logical query while no snapshot/timer is admitted.
        hide();QApplication::processEvents();findField->setText("two");
        const auto hiddenVersion=countingVersion;
        countSearch();QThread::msleep(120);QApplication::processEvents();
        if(counting||!countPending||searchTimer->isActive()||countingVersion!=hiddenVersion)return false;
        show();QApplication::processEvents();
        if(!settle("1 matches"))return false;

        // An old worker completing after clearing the field must never
        // overwrite the immediate zero result or restart another job.
        gate=std::make_shared<QSemaphore>();
        counting=true;countingVersion=++queryVersion;
        counter.setFuture(QtConcurrent::run([gate]{gate->acquire();SearchResult r;r.count=99;return r;}));
        findField->clear();countSearch();const auto emptyVersion=countingVersion;
        const bool empty=searchMessage->text()=="0 matches"&&!countPending&&!searchTimer->isActive();
        gate->release();
        if(!empty||!settle("0 matches")||countingVersion!=emptyVersion)return false;
        fprintf(stderr,"Search count empty no worker/snapshot, completion-driven latest query, hidden resume and stale clear PASS\n");
        return true;
    }
    bool slimStyleSmoke() {
        add({},QStringLiteral("scroll line\n").repeated(600),QStringLiteral("slim style"),false);
        show();QApplication::processEvents();auto *e=current().editor;
        auto *bar=e->displayVertical;
        if(bar)fprintf(stderr,"STYLE_BAR width=%d height=%d range=%d min=%d hint=%d\n",bar->width(),bar->height(),bar->maximum(),bar->minimum(),bar->sizeHint().width());
        if(!bar||bar->width()!=6||bar->maximum()<=0){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        bar->setValue(bar->minimum());QApplication::processEvents();
        auto sliderOption=[](QScrollBar *bar){
            QStyleOptionSlider opt;opt.initFrom(bar);opt.rect=bar->rect();
            opt.orientation=bar->orientation();opt.minimum=bar->minimum();opt.maximum=bar->maximum();
            opt.sliderPosition=bar->sliderPosition();opt.sliderValue=bar->value();opt.pageStep=bar->pageStep();
            opt.singleStep=bar->singleStep();opt.upsideDown=bar->invertedAppearance();
            opt.subControls=QStyle::SC_All;return opt;
        };
        auto thumb=[&](QScrollBar *bar){auto opt=sliderOption(bar);return bar->style()->subControlRect(QStyle::CC_ScrollBar,&opt,QStyle::SC_ScrollBarSlider,bar);};
        auto verifyBar=[&](QScrollBar *bar){
            const auto opt=sliderOption(bar);
            const auto slider=thumb(bar);
            const auto groove=bar->style()->subControlRect(QStyle::CC_ScrollBar,&opt,QStyle::SC_ScrollBarGroove,bar);
            const auto before=bar->style()->subControlRect(QStyle::CC_ScrollBar,&opt,QStyle::SC_ScrollBarSubPage,bar);
            const auto after=bar->style()->subControlRect(QStyle::CC_ScrollBar,&opt,QStyle::SC_ScrollBarAddPage,bar);
            const bool vertical=bar->orientation()==Qt::Vertical;
            if(groove!=bar->rect()||!groove.contains(slider)||(vertical?slider.width():slider.height())!=6||
               (vertical?groove.height()-slider.height():groove.width()-slider.width())!=
               (vertical?before.height()+after.height():before.width()+after.width())||
               !bar->style()->subControlRect(QStyle::CC_ScrollBar,&opt,QStyle::SC_ScrollBarAddLine,bar).isEmpty()||
               !bar->style()->subControlRect(QStyle::CC_ScrollBar,&opt,QStyle::SC_ScrollBarSubLine,bar).isEmpty()||
               bar->style()->hitTestComplexControl(QStyle::CC_ScrollBar,&opt,slider.center(),bar)!=QStyle::SC_ScrollBarSlider){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
            const auto pix=bar->grab();const auto image=pix.toImage();const qreal dpr=pix.devicePixelRatio();
            if(image.isNull()){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
            const auto at=[&](int x,int y){return image.pixelColor(qBound(0,qFloor((x+.5)*dpr),image.width()-1),qBound(0,qFloor((y+.5)*dpr),image.height()-1));};
            const auto base=bar->palette().color(QPalette::Base);
            const auto a=vertical?at(0,slider.center().y()):at(slider.center().x(),0);
            const auto b=vertical?at(slider.width()-1,slider.center().y()):at(slider.center().x(),slider.height()-1);
            if(a.rgba()==base.rgba()||b.rgba()==base.rgba()){fprintf(stderr,"STYLE_THUMB invisible full-width thumb dpr=%.2f\n",dpr);return false;}
            const auto empty=!after.isEmpty()?after:before;
            if(!empty.isEmpty()&&at(empty.center().x(),empty.center().y()).rgba()!=base.rgba()){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
            return true;
        };
        if(!verifyBar(bar)){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        // Real native mouse press/move/release: QScrollBar must still own
        // dragging and the editor proxy must commit it to the hidden native bar.
        auto drag=[&](QScrollBar *bar,QPoint from,QPoint to){
            QMouseEvent press(QEvent::MouseButtonPress,QPointF(from),QPointF(bar->mapToGlobal(from)),Qt::LeftButton,Qt::LeftButton,Qt::NoModifier);
            QApplication::sendEvent(bar,&press);if(!bar->isSliderDown()){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
            QMouseEvent move(QEvent::MouseMove,QPointF(to),QPointF(bar->mapToGlobal(to)),Qt::NoButton,Qt::LeftButton,Qt::NoModifier);
            QApplication::sendEvent(bar,&move);
            QMouseEvent release(QEvent::MouseButtonRelease,QPointF(to),QPointF(bar->mapToGlobal(to)),Qt::LeftButton,Qt::NoButton,Qt::NoModifier);
            QApplication::sendEvent(bar,&release);return !bar->isSliderDown();
        };
        const QPoint from=thumb(bar).center(),to(from.x(),bar->height()/2);
        if(!drag(bar,from,to)||bar->value()<=bar->minimum()||e->verticalScrollBar()->value()<=0||!verifyBar(bar)){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        // Horizontal and inverted geometry on a real scrollbar sharing the
        // scoped proxy, independent of whether wrapping currently needs one.
        QScrollBar horizontal(Qt::Horizontal,this);horizontal.setObjectName("pixelHorizontalScrollBar");smallthingz::useSlimBar(&horizontal);horizontal.setRange(-20,180);horizontal.setPageStep(20);
        horizontal.resize(180,6);horizontal.setValue(80);horizontal.show();QApplication::processEvents();
        if(!verifyBar(&horizontal)){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        horizontal.setInvertedAppearance(true);horizontal.setValue(20);if(!verifyBar(&horizontal)){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        // Explicit light/dark palettes prove actual cross-axis gloss, not a
        // hidden/flat replacement or a hard-coded color. Keep app palette intact.
        for(bool dark:{false,true}){
            auto palette=horizontal.palette();palette.setColor(QPalette::Base,dark?QColor(25,26,27):QColor(245,246,247));
            palette.setColor(QPalette::Text,dark?QColor(245,246,247):QColor(25,26,27));palette.setColor(QPalette::Mid,QColor(120,130,140));
            auto o=sliderOption(&horizontal);o.palette=palette;o.state=QStyle::State_Enabled;
            QImage image(QSize(180,6)*horizontal.devicePixelRatioF(),QImage::Format_ARGB32_Premultiplied);image.setDevicePixelRatio(horizontal.devicePixelRatioF());image.fill(Qt::transparent);
            {QPainter painter(&image);horizontal.style()->drawComplexControl(QStyle::CC_ScrollBar,&o,&painter,&horizontal);}
            const auto r=thumb(&horizontal);const int x=qBound(0,int((r.center().x()+.5)*image.devicePixelRatio()),image.width()-1);
            if(image.pixelColor(x,0)==image.pixelColor(x,image.height()-1)||image.pixelColor(x,0)==palette.color(QPalette::Base)||image.pixelColor(x,image.height()-1)==palette.color(QPalette::Base))return false;
        }
        horizontal.hide();
        bool menuOk=false;
        QTimer::singleShot(0,this,[&]{
            auto *menu=e->findChild<QMenu*>("editorContextMenu");if(!menu)return;
            const auto actions=menu->actions();if(actions.size()!=9){menu->close();return;}
            auto *selected=actions.last();menu->setActiveAction(selected);menu->repaint();
            const auto row=menu->actionGeometry(selected);const auto pix=menu->grab();const auto image=pix.toImage();const qreal dpr=pix.devicePixelRatio();
            const auto color=smallthingz::ChromePalette::mix(smallthingz::ChromePalette::color(qApp->palette(),menu->palette().currentColorGroup(),smallthingz::ChromePalette::Region::Chrome),menu->palette().color(QPalette::Highlight),.32);
            auto edge=[&](QPoint p){return image.pixelColor(qBound(0,qFloor((p.x()+.5)*dpr),image.width()-1),qBound(0,qFloor((p.y()+.5)*dpr),image.height()-1));};
            menuOk=smallthingz::detail::menuShortcutAdmission(menu)==smallthingz::detail::MenuShortcutAdmission::Context&&
              !image.isNull()&&row.left()==1&&row.width()==menu->width()-2&&row.height()>=24&&
              menu->style()->pixelMetric(QStyle::PM_MenuPanelWidth,nullptr,menu)==1&&
              menu->style()->pixelMetric(QStyle::PM_SmallIconSize,nullptr,menu)==16&&
              edge(row.topLeft()+QPoint(1,1)).rgba()==color.rgba()&&edge(row.topRight()+QPoint(-1,1)).rgba()==color.rgba()&&
              edge(row.bottomLeft()+QPoint(1,-1)).rgba()==color.rgba()&&edge(row.bottomRight()+QPoint(-1,-1)).rgba()==color.rgba();
            if(!qEnvironmentVariableIsEmpty("MYTED_THEME_SHOTS"))pix.save(QDir(qEnvironmentVariable("MYTED_THEME_SHOTS")).filePath("editor-sharp-menu.png"));
            selected->trigger();menu->close();
        });
        QContextMenuEvent right(QContextMenuEvent::Mouse,QPoint(30,30),e->viewport()->mapToGlobal(QPoint(30,30)));
        QApplication::sendEvent(e->viewport(),&right);
        if(!menuOk||!e->textCursor().hasSelection()){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        fprintf(stderr,"SLIM_STYLE PASS dpr=%.2f width=%d native drag and square selected row pixels\n",devicePixelRatioF(),bar->width());
        return true;
    }
    bool themeRegionsSmoke() {
        // Native light/dark and flat palettes, with a live palette change on
        // one actual window rather than constructing a new themed window.
        const auto original=qApp->palette();
        resize(1000,700);show();add({},"one\ntwo\n","regions.txt");
        auto *e=current().editor;
        findReplace();menuBar()->show();historyPanel->show();
        auto fail=[](const char *what){fprintf(stderr,"THEME_REGIONS FAIL %s\n",what);return false;};
        for(int kind=0;kind<3;++kind){
            QPalette native=original;
            const QColor base=kind==1?QColor(253,251,249):QColor(35,38,41);
            const QColor text=kind==1?QColor(20,25,30):QColor(239,240,241);
            native.setColor(QPalette::Base,base);
            native.setColor(QPalette::Window,kind==2?base:kind==1?QColor(239,236,233):QColor(49,54,59));
            native.setColor(QPalette::Text,text);native.setColor(QPalette::WindowText,text);
            qApp->setPalette(native);
            for(int i=0;i<3;++i)QApplication::processEvents();
            const auto chrome=smallthingz::ChromePalette::color(native,smallthingz::ChromePalette::Region::Chrome);
            const auto side=smallthingz::ChromePalette::color(native,smallthingz::ChromePalette::Region::Side);
            const auto popup=chrome;
            const auto tooltip=QToolTip::palette();
            for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled})
                if(tooltip.color(group,QPalette::ToolTipBase)!=smallthingz::ChromePalette::color(native,group,smallthingz::ChromePalette::Region::Chrome)||
                   tooltip.color(group,QPalette::ToolTipText)!=native.color(group,QPalette::WindowText))return fail("tooltip fallback or stale palette");
            if(chrome.rgba()==base.rgba()||side.rgba()==base.rgba()||side.rgba()==chrome.rgba())return fail("indistinguishable surfaces");
            if(e->palette().color(QPalette::Base).rgba()!=base.rgba()||qApp->palette().color(QPalette::Base).rgba()!=base.rgba()||
                e->palette().color(QPalette::Text).rgba()!=text.rgba())return fail("editor or global roles overridden");
            for(auto *region:{tabStrip,searchPanel,static_cast<QWidget*>(menuBar())})
                if(region->palette().color(QPalette::Window).rgba()!=chrome.rgba())return fail("navigation/search palette not refreshed");
            if(findField->palette().color(QPalette::Base).rgba()!=base.rgba())return fail("line edit base overridden");
            // Exercise the actual editor's scoped native tab shape with
            // dark/light/flat palettes, not an unrelated standalone painter.
            QStyleOptionTab tab;tab.initFrom(tabs);tab.rect=QRect(0,0,100,26);
            tab.shape=QTabBar::RoundedNorth;tab.state=QStyle::State_Enabled|QStyle::State_Selected;
            QImage tabPixels(tab.rect.size(),QImage::Format_ARGB32);
            {QPainter p(&tabPixels);tabs->style()->drawControl(QStyle::CE_TabBarTabShape,&tab,&p,tabs);}
            if(tabPixels.pixelColor(50,5).rgba()!=tab.palette.color(QPalette::Base).rgba()||
               tabPixels.pixelColor(50,25).rgba()!=tab.palette.color(QPalette::Highlight).rgba()||
               tabPixels.pixelColor(50,23).rgba()!=tab.palette.color(QPalette::Base).rgba())return fail("flat accent tab");
            tab.state=QStyle::State_Enabled|QStyle::State_MouseOver;
            {QPainter p(&tabPixels);tabs->style()->drawControl(QStyle::CE_TabBarTabShape,&tab,&p,tabs);}
            if(tabPixels.pixelColor(50,5).rgba()!=smallthingz::ChromePalette::mix(tab.palette.color(QPalette::Window),tab.palette.color(QPalette::Highlight),.12).rgba())return fail("tab hover tint");
            auto*close=qobject_cast<QToolButton*>(tabs->tabButton(tabs->currentIndex(),QTabBar::RightSide));
            if(!close||close->icon().isNull()||close->width()<close->iconSize().width()+4||!newBufferButton||newBufferButton->height()<newBufferButton->fontMetrics().height()+8||
               !minimizeButton||minimizeButton->icon().isNull()||!maximizeButton||maximizeButton->icon().isNull()||!closeWindowButton||closeWindowButton->icon().isNull())return fail("native chrome icon geometry");
            e->showHistory(historyPanel,historyGraph);QApplication::processEvents();
            if(historyGraph->palette().color(QPalette::Base).rgba()!=side.rgba())return fail("history theme not refreshed");
            const auto image=historyGraph->viewport()->grab().toImage();
            if(image.isNull()||image.pixelColor(image.width()-2,image.height()-2).rgba()!=side.rgba())return fail("history painted wrong background");
            const auto search=searchPanel->grab().toImage();
            if(search.isNull()||search.pixelColor(1,1).rgba()!=chrome.rgba())return fail("search painted wrong background");
            QMenu menu(this);QStyleOptionMenuItem item;item.initFrom(&menu);item.rect=QRect(0,0,100,25);
            item.menuItemType=QStyleOptionMenuItem::Normal;item.state=QStyle::State_Enabled;
            QImage pixels(item.rect.size(),QImage::Format_ARGB32);pixels.fill(Qt::transparent);
            {QPainter p(&pixels);menu.style()->drawPrimitive(QStyle::PE_PanelMenu,&item,&p,&menu);}
            if(pixels.pixelColor(1,1).rgba()!=popup.rgba()||pixels.pixelColor(0,0).rgba()==popup.rgba())return fail("menu panel tint/frame");
            {QPainter p(&pixels);menu.style()->drawControl(QStyle::CE_MenuItem,&item,&p,&menu);}
            if(pixels.pixelColor(0,0).rgba()!=popup.rgba())return fail("menu row tint");
            item.state|=QStyle::State_Selected;
            {QPainter p(&pixels);menu.style()->drawControl(QStyle::CE_MenuItem,&item,&p,&menu);}
            if(pixels.pixelColor(0,0).rgba()!=smallthingz::ChromePalette::mix(popup,native.color(QPalette::Highlight),.32).rgba())return fail("subtle square selection");
        }
        // Distinguish the effective menu color groups; a solid checked
        // marker uses exactly the same foreground as text (no glyph AA).
        QPalette grouped=original;
        grouped.setColor(QPalette::Active,QPalette::Base,QColor(26,30,35));
        grouped.setColor(QPalette::Active,QPalette::Window,QColor(40,45,50));
        grouped.setColor(QPalette::Active,QPalette::WindowText,QColor(250,250,250));
        grouped.setColor(QPalette::Active,QPalette::Highlight,QColor(30,110,180));
        grouped.setColor(QPalette::Active,QPalette::HighlightedText,QColor(255,255,255));
        grouped.setColor(QPalette::Inactive,QPalette::Base,QColor(235,236,238));
        grouped.setColor(QPalette::Inactive,QPalette::Window,QColor(210,215,220));
        grouped.setColor(QPalette::Inactive,QPalette::WindowText,QColor(15,25,35));
        grouped.setColor(QPalette::Inactive,QPalette::Highlight,QColor(170,200,230));
        grouped.setColor(QPalette::Inactive,QPalette::HighlightedText,QColor(20,35,50));
        grouped.setColor(QPalette::Disabled,QPalette::Base,QColor(80,82,84));
        grouped.setColor(QPalette::Disabled,QPalette::Window,QColor(105,108,110));
        grouped.setColor(QPalette::Disabled,QPalette::WindowText,QColor(160,164,168));
        qApp->setPalette(grouped);QApplication::processEvents();
        QMenu menu(this);QStyleOptionMenuItem item;item.initFrom(&menu);
        item.rect=QRect(0,0,100,25);item.direction=Qt::LeftToRight;
        item.menuItemType=QStyleOptionMenuItem::Normal;
        item.menuHasCheckableItems=true;item.checkType=QStyleOptionMenuItem::Exclusive;item.checked=true;
        for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
            const bool enabled=group!=QPalette::Disabled;
            item.palette=grouped;
            // Explicit disabled state must win even when supplied an active palette.
            item.palette.setCurrentColorGroup(enabled?group:QPalette::Active);
            item.state=enabled?QStyle::State_Enabled:QStyle::State_None;
            const auto surface=smallthingz::ChromePalette::color(grouped,group,smallthingz::ChromePalette::Region::Chrome);
            const auto foreground=grouped.color(group,QPalette::WindowText);
            const auto outline=smallthingz::ChromePalette::mix(surface,foreground,.13);
            QImage pixels(item.rect.size(),QImage::Format_ARGB32);pixels.fill(Qt::transparent);
            {QPainter p(&pixels);menu.style()->drawPrimitive(QStyle::PE_PanelMenu,&item,&p,&menu);}
            if(pixels.pixelColor(1,1).rgba()!=surface.rgba()||pixels.pixelColor(0,0).rgba()!=outline.rgba())return fail("menu color-group panel/frame");
            {QPainter p(&pixels);menu.style()->drawControl(QStyle::CE_MenuItem,&item,&p,&menu);}
            if(pixels.pixelColor(0,0).rgba()!=surface.rgba()||pixels.pixelColor(12,12).rgba()!=foreground.rgba())return fail("menu color-group row foreground/surface");
            item.state|=QStyle::State_Selected;
            {QPainter p(&pixels);menu.style()->drawControl(QStyle::CE_MenuItem,&item,&p,&menu);}
            const auto selectedBg=enabled?smallthingz::ChromePalette::mix(surface,grouped.color(group,QPalette::Highlight),.32):surface;
            const auto selectedFg=foreground;
            if(pixels.pixelColor(0,0).rgba()!=selectedBg.rgba()||pixels.pixelColor(12,12).rgba()!=selectedFg.rgba())return fail("menu color-group selected contrast");
        }
        // Real native menu layout: later shortcut cannot consume the
        // already measured earlier title, and no submenu column is charged
        // when none exists. Qt still owns shortcut dispatch and positioning.
        QMenu columnsMenu(this);
        auto *first=columnsMenu.addAction("A reasonably long first menu action");
        auto *last=columnsMenu.addAction("Later");last->setShortcut(QKeySequence("Ctrl+Shift+Alt+K"));last->setShortcutVisibleInContextMenu(true);
        columnsMenu.ensurePolished();columnsMenu.resize(columnsMenu.sizeHint());
        const auto fm=columnsMenu.fontMetrics();
        const int titleWidth=fm.horizontalAdvance(first->text()),shortcutWidth=fm.horizontalAdvance(last->shortcut().toString(QKeySequence::NativeText));
        if(columnsMenu.actionGeometry(first).width()<titleWidth+14||columnsMenu.actionGeometry(last).width()<fm.horizontalAdvance(last->text())+shortcutWidth+26)return fail("native menu shortcut geometry");
        qApp->setPalette(original);fprintf(stderr,"THEME_REGIONS PASS live dark/light/flat palette, tab shape, icons and menu pixels\n");return true;
    }
    bool themeVisibilitySmoke() {
        // Private app palette simulates the platform delivering its actual
        // live theme; production must not override global or document roles.
        QPalette dark=qApp->palette();
        dark.setColor(QPalette::Window,QColor(49,54,59));
        dark.setColor(QPalette::Base,QColor(35,38,41));
        dark.setColor(QPalette::Text,QColor(239,240,241));
        dark.setColor(QPalette::WindowText,QColor(239,240,241));
        dark.setColor(QPalette::Highlight,QColor(17,123,190));
        qApp->setPalette(dark);theme();
        show();add({},"let value = 42;\n","theme.rs");QApplication::processEvents();
        auto *e=current().editor;e->setReadOnly(false);
        const auto rolesMatch=[&](const QPalette &expected){
            for(auto role:{QPalette::Window,QPalette::Base,QPalette::Text,QPalette::WindowText,
                           QPalette::Highlight,QPalette::HighlightedText,QPalette::Button,QPalette::ButtonText})
                if(qApp->palette().color(role)!=expected.color(role)||e->palette().color(role)!=expected.color(role)){fprintf(stderr,"STYLE_ROLE %d expected=%s app=%s editor=%s\n",int(role),qPrintable(expected.color(role).name()),qPrintable(qApp->palette().color(role).name()),qPrintable(e->palette().color(role).name()));return false;}
            return true;
        };
        if(!rolesMatch(dark)||!e->highlight->dark||
           qApp->styleSheet().contains("QMenu")||qApp->styleSheet().contains("QScrollBar")){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        QPalette light=dark;
        light.setColor(QPalette::Window,QColor(239,236,233));
        light.setColor(QPalette::Base,QColor(253,251,249));
        light.setColor(QPalette::Text,QColor(20,25,30));
        light.setColor(QPalette::WindowText,QColor(22,27,32));
        light.setColor(QPalette::Highlight,QColor(160,50,170));
        qApp->setPalette(light);
        for(int i=0;i<3;++i)QApplication::processEvents();
        if(!rolesMatch(light)||e->highlight->dark){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        qApp->setPalette(dark);for(int i=0;i<3;++i)QApplication::processEvents();
        if(!rolesMatch(dark)||!e->highlight->dark){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        e->moveCursor(QTextCursor::End);e->insertPlainText("next");auto edited=e->toPlainText();
        bool menuOk=false;QTimer::singleShot(0,this,[&]{
            auto *menu=e->findChild<QMenu*>("editorContextMenu");if(!menu)return;
            const auto actions=menu->actions();
            menuOk=actions.size()==9&&actions[0]->text()=="Undo"&&actions[0]->isEnabled()&&
                actions[1]->text()=="Redo"&&!actions[1]->isEnabled()&&
                actions[1]->shortcuts().contains(QKeySequence("Ctrl+Y"))&&actions[1]->shortcuts().contains(QKeySequence("Ctrl+Shift+Z"))&&actions.last()->text()=="Select all";
            if(!qEnvironmentVariableIsEmpty("MYTED_THEME_SHOTS"))
                menu->grab().save(QDir(qEnvironmentVariable("MYTED_THEME_SHOTS")).filePath("editor-native-menu.png"));
            if(menuOk)actions[0]->trigger();
            menu->close();
        });
        QContextMenuEvent right(QContextMenuEvent::Mouse,QPoint(30,30),e->viewport()->mapToGlobal(QPoint(30,30)));
        QApplication::sendEvent(e->viewport(),&right);
        if(!menuOk||e->toPlainText()==edited){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        QApplication::processEvents();
        e->setFocus();
        auto chord=[](QWidget *target,int key,Qt::KeyboardModifiers modifiers){
            QKeyEvent press(QEvent::KeyPress,key,modifiers);
            QApplication::sendEvent(target,&press);
            QKeyEvent release(QEvent::KeyRelease,key,modifiers);
            QApplication::sendEvent(target,&release);
        };
        QAction *redoMenu=nullptr;
        for(auto *action:actions())if(action->text()=="Redo")redoMenu=action;
        if(!redoMenu||!redoMenu->shortcuts().contains(QKeySequence("Ctrl+Y"))||
           !redoMenu->shortcuts().contains(QKeySequence("Ctrl+Shift+Z"))){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        chord(e,Qt::Key_Y,Qt::ControlModifier);if(e->toPlainText()!=edited){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        chord(e,Qt::Key_Z,Qt::ControlModifier);if(e->toPlainText()==edited){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        chord(e,Qt::Key_Z,Qt::ControlModifier|Qt::ShiftModifier);if(e->toPlainText()!=edited){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        findReplace();findField->setText("needle");
        chord(findField,Qt::Key_Z,Qt::ControlModifier);
        chord(findField,Qt::Key_Y,Qt::ControlModifier);
        chord(findField,Qt::Key_Z,Qt::ControlModifier|Qt::ShiftModifier);
        if(e->toPlainText()!=edited){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        closeSearch();
        if(!qEnvironmentVariableIsEmpty("MYTED_THEME_SHOTS"))
            grab().save(QDir(qEnvironmentVariable("MYTED_THEME_SHOTS")).filePath("editor-native-theme.png"));
        hide();QApplication::processEvents();
        e->moveCursor(QTextCursor::End);e->insertPlainText(" hidden");
        const auto hidden=e->toPlainText();
        if(!hidden.endsWith(" hidden")||!e->highlight->visualWorkPending()||e->highlight->visualTimerActive()){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        QApplication::processEvents();e->undo();e->redo();
        if(e->toPlainText()!=hidden||e->highlight->visualTimerActive()){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        show();QApplication::processEvents();e->highlight->waitForHighlight();
        if(e->toPlainText()!=hidden){fprintf(stderr,"STYLE_GATE FAILED at %d\n",__LINE__);return false;}
        fprintf(stderr,"Native theme/context history and hidden/exposure-gated visual work PASS\n");
        return true;
    }
    bool multicursorProjectionSmoke() {
        Editor e;e.resize(640,180);e.highlight->overrideLanguage="Plain Text";
        constexpr int count=50000;
        e.setPlainText(QStringLiteral("word x\n").repeated(count));e.show();QApplication::processEvents();
        QList<Selection> ranges;ranges.reserve(count);
        for(int i=0;i<count;++i){const int pos=i*7;ranges.append({pos,pos+(i%2?3:0)});}
        // Exercise production selection mutation, including a primary caret
        // and its synchronous viewport signals.
        e.selectMatches(std::move(ranges));QApplication::processEvents();
        auto parity=[&]{
            const auto [lo,hi]=e.visibleRange();const auto actual=e.extraSelections();
            qsizetype seen=0;
            for(const auto &c:std::as_const(e.extra))
                if(c.hasSelection()&&qMax(c.anchor,c.pos)>=lo&&qMin(c.anchor,c.pos)<=hi){
                    if(seen>=actual.size()||actual[seen].cursor.anchor()!=c.anchor||actual[seen].cursor.position()!=c.pos)return false;
                    ++seen;
                }
            return actual.size()==seen;
        };
        for(int target:{0,count/2,count-20}){
            e.verticalScrollBar()->setValue(target);QApplication::processEvents();
            const auto [lo,hi]=e.visibleRange();const auto [first,last]=e.visibleExtraSpan(lo,hi);
            if(last-first>64||first<0||last>e.extra.size()||!parity())return false;
        }
        // Inserting before all ranges maps their endpoints monotonically;
        // scrolling should still use the bounded span without revalidation.
        QTextCursor edit(e.document());edit.setPosition(0);edit.insertText("z");
        e.verticalScrollBar()->setValue(count/2);QApplication::processEvents();
        auto [lo,hi]=e.visibleRange();
        auto [first,last]=e.visibleExtraSpan(lo,hi);
        if(last-first>64||!parity())return false;
        // Reversed, overlapping, unsorted ranges must retain their original
        // presentation order; do not reorder primary/drag semantics.
        const int pos=lo+1;
        const auto primary=e.textCursor();
        e.extra={{pos+3,pos},{pos+1,pos+4},{0,2},{pos+6,pos+6}};
        e.paintCursors();
        if(e.visibleExtraSpan(lo,hi)!=QPair<qsizetype,qsizetype>{0,e.extra.size()}||!parity()||e.textCursor()!=primary)return false;
        fprintf(stderr,"MULTICURSOR_PROJECTION PASS 50000 ranges, bounded visible span, edit mapping and arbitrary ordering parity\n");
        return true;
    }
    bool pixelScrollSmoke() {
        show();add({},QString("a sample line with emoji 👨‍👩‍👧‍👦 and wrapped words ").repeated(10)+"\n"+QString("second physical paragraph\n").repeated(300),"pixel scroll");
        auto *e=current().editor;e->highlight->overrideLanguage="Plain Text";resize(620,460);QApplication::processEvents();
        auto *bar=e->displayVerticalBar();auto *native=e->verticalScrollBar();
        if(!bar->isVisible()||bar==native||bar->maximum()<=native->maximum())return false;
        const auto text=e->toPlainText();
        QTextCursor probe(e->document());probe.setPosition(65);
        auto visual=[&]{return e->viewport()->mapTo(e->scrollHost,e->cursorRect(probe).topLeft()).y();};
        auto wheel=[&](int dy,Qt::ScrollPhase phase,bool pixel=true){
            QPointF pos(20,40);QWheelEvent event(pos,e->viewport()->mapToGlobal(pos.toPoint()),pixel?QPoint(0,dy):QPoint(),pixel?QPoint():QPoint(0,dy),Qt::NoButton,Qt::NoModifier,phase,false);
            QApplication::sendEvent(e->viewport(),&event);QApplication::processEvents();
        };
        bar->setValue(0);QApplication::processEvents();const int start=visual();
        wheel(0,Qt::ScrollBegin);wheel(-1,Qt::ScrollUpdate);
        if(native->value()!=0||visual()!=start-1||bar->value()==0)return false;
        wheel(-2,Qt::ScrollUpdate);wheel(-3,Qt::ScrollMomentum);
        if(visual()!=start-6)return false;
        wheel(0,Qt::ScrollEnd);
        if(visual()!=start-6)return false;
        wheel(6,Qt::ScrollUpdate);if(native->value()!=0||visual()!=start)return false;
        const int step=e->currentLineStep();
        wheel(-(step+3),Qt::ScrollUpdate);
        if(native->value()!=1||qAbs(visual()-(start-step-3))>1)return false;
        // Selection and hit coordinates stay native-local after child motion.
        QTextCursor selected(e->document());selected.setPosition(85);selected.setPosition(92,QTextCursor::KeepAnchor);e->setTextCursor(selected);
        const auto center=e->cursorRect(selected).center();
        if(qAbs(e->cursorForPosition(center).position()-selected.position())>1)return false;
        const auto preserved=e->textCursor();
        wheel(-1,Qt::ScrollMomentum);
        if(e->textCursor()!=preserved||e->toPlainText()!=text)return false;
        bar->setValue(bar->maximum()/2);QApplication::processEvents();
        if(native->value()<native->maximum()/3||native->value()>native->maximum()*2/3)return false;
        bar->setValue(bar->maximum());QApplication::processEvents();
        if(native->value()!=native->maximum()||e->clippedRows().first!=0)return false;
        bar->setValue(0);QApplication::processEvents();if(native->value()!=0)return false;
        fprintf(stderr,"Pixel scroll actual wrapped subline, platform momentum, selection/hit and scrollbar PASS; line step=%d proxy max=%d native max=%d\n",step,bar->maximum(),native->maximum());
        return true;
    }
    bool pagedShiftWheelSmoke() {
        // No actual mapped file: use the exact native editor/scroll host
        // and observe the same page callback the workspace installs.
        auto *e=new Editor;
        EditorScrollHost host(e);
        host.resize(540,360);
        e->setLineWrapMode(QPlainTextEdit::NoWrap);
        e->highlight->overrideLanguage="Plain Text";
        e->setPlainText((QString(180,'x')+'\n').repeated(100));
        host.show();QApplication::processEvents();
        auto *v=e->verticalScrollBar(),*h=e->horizontalScrollBar();
        QList<bool> pages;
        e->pageScroll=[&](bool next){pages.append(next);};
        auto wheel=[&](int dy,bool pixel,Qt::KeyboardModifiers mods,Qt::ScrollPhase phase,int dx=0){
            QPointF pos(20,40);
            QWheelEvent event(pos,e->viewport()->mapToGlobal(pos.toPoint()),
                pixel?QPoint(dx,dy):QPoint(),pixel?QPoint():QPoint(0,dy),
                Qt::NoButton,mods,phase,false);
            QApplication::sendEvent(e->viewport(),&event);QApplication::processEvents();
        };
        auto boundary=[&](bool bottom){
            auto *proxy=e->displayVerticalBar();
            proxy->setValue(bottom?proxy->maximum():proxy->minimum());
            QApplication::processEvents();
            return v->maximum()>v->minimum()
                &&v->value()==(bottom?v->maximum():v->minimum())
                &&e->clippedRows().first==0;
        };
        if(h->maximum()-h->minimum()<32)return false;
        for(bool bottom:{false,true}){
            pages.clear();if(!boundary(bottom))return false;
            h->setValue((h->minimum()+h->maximum())/2);
            const int dx=bottom?-3:3;
            for(auto phase:{Qt::ScrollUpdate,Qt::ScrollMomentum}){
                const int x=h->value(),y=e->displayVerticalBar()->value();
                wheel(0,true,Qt::NoModifier,phase,dx);
                if(h->value()!=x-dx||e->displayVerticalBar()->value()!=y||!pages.isEmpty()){
                    fprintf(stderr,"PAGED_SHIFT_WHEEL horizontal pixel delta expected %d got %d\n",-dx,h->value()-x);
                    return false;
                }
                // Real touchpads deliver both axes; a small outward
                // vertical component must not admit a mapped page change.
                const int diagonalX=h->value();
                wheel(bottom?-1:1,true,Qt::NoModifier,phase,dx);
                if(h->value()!=diagonalX-dx||e->displayVerticalBar()->value()!=y||!pages.isEmpty()){
                    fprintf(stderr,"PAGED_SHIFT_WHEEL diagonal horizontal owner lost at %s\n",bottom?"bottom":"top");
                    return false;
                }
            }
            // Even at the horizontal limit the same gesture is consumed;
            // exhausting horizontal motion does not leak into page change.
            h->setValue(bottom?h->maximum():h->minimum());
            const int edge=h->value();
            wheel(bottom?-1:1,true,Qt::NoModifier,Qt::ScrollMomentum,dx);
            if(!pages.isEmpty()||h->value()!=edge||!boundary(bottom))return false;
            // A genuinely vertical-dominant diagonal still navigates.
            wheel(bottom?-8:8,true,Qt::NoModifier,Qt::ScrollUpdate,dx);
            if(pages!=QList<bool>{bottom}||h->value()!=edge)return false;
            for(bool pixel:{false,true}){
                pages.clear();if(!boundary(bottom))return false;
                h->setValue((h->minimum()+h->maximum())/2);
                const int before=h->value();
                wheel(bottom?(pixel?-8:-120):(pixel?8:120),pixel,Qt::ShiftModifier,
                      pixel?Qt::ScrollUpdate:Qt::NoScrollPhase);
                if(!pages.isEmpty()||!(bottom?h->value()>before:h->value()<before)
                   ||v->value()!=(bottom?v->maximum():v->minimum()))return false;
                const int after=h->value();
                wheel(0,true,Qt::ShiftModifier,Qt::ScrollEnd);
                if(!pages.isEmpty()||h->value()!=after)return false;
                if(!boundary(bottom))return false;
                wheel(bottom?(pixel?-8:-120):(pixel?8:120),pixel,Qt::NoModifier,
                      pixel?Qt::ScrollMomentum:Qt::NoScrollPhase);
                if(pages!=QList<bool>{bottom}||h->value()!=after)return false;
            }
        }
        // Shift still follows the ordinary vertical fallback when no
        // horizontal range exists; Ctrl never enters the page callback.
        e->setPlainText(QStringLiteral("short line\n").repeated(100));
        QApplication::processEvents();
        if(h->maximum()!=0||!boundary(false))return false;
        pages.clear();
        wheel(120,false,Qt::ControlModifier,Qt::NoScrollPhase);
        if(!pages.isEmpty()||!boundary(false))return false;
        wheel(120,false,Qt::ShiftModifier,Qt::NoScrollPhase);
        if(pages!=QList<bool>{false})return false;
        pages.clear();
        wheel(1,true,Qt::NoModifier,Qt::ScrollUpdate,8);
        if(pages!=QList<bool>{false})return false;
        fprintf(stderr,"PAGED_SHIFT_WHEEL PASS native top/bottom angle/pixel and diagonal horizontal precedence, vertical and no-overflow fallback\n");
        return true;
    }
    bool scrollEndSmoke() {
        Editor e;
        e.resize(640, 480);
        e.show();
        for (const auto &text : {QString("first\nlast"), QString("line\n").repeated(100), QString("only")}) {
            e.setPlainText(text);
            QApplication::processEvents();
            auto *bar = e.verticalScrollBar();
            bar->setValue(bar->maximum());
            QApplication::processEvents();
            QTextCursor end(e.document());
            end.movePosition(QTextCursor::End);
            if (qAbs(e.cursorRect(end).top()) > 4 || e.toPlainText() != text)
                return false;
        }
        return true;
    }
    bool scrollSmoke() {
        show();
        auto count = qEnvironmentVariableIntValue("MYTED_SCROLL_LINES");
        if (!count)
            count = 300000;
        add({}, QString("let value = 123; // sample text\n").repeated(count), "scroll.rs");
        auto *e = current().editor;
        QApplication::processEvents();
        auto *bar = e->displayVerticalBar();
        if (!bar->isVisible() || bar->maximum() < 100)
            return false;
        int changes = 0;
        auto connection = connect(bar, &QScrollBar::valueChanged, this, [&] { ++changes; });
        QList<qint64> frames;
        QElapsedTimer clock;
        clock.start();
        bar->setSliderDown(true);
        auto *coalescer = bar->findChild<QTimer *>("mytedScrollFrame");
        if (!coalescer || coalescer->isActive())
            return false;
        int target = 0;
        for (int frame = 0; frame < 90; ++frame) {
            auto start = clock.nsecsElapsed();
            for (int j = 0; j < 12; ++j) {
                target = int(qint64(bar->maximum()) * (frame * 12 + j + 1) / 1100);
                bar->setSliderPosition(target);
            }
            QApplication::processEvents();
            frames.append((clock.nsecsElapsed() - start) / 1000);
            if (frames.last() < 16000)
                QThread::usleep(16000 - frames.last());
        }
        QThread::msleep(40);
        QApplication::processEvents();
        if (coalescer->isActive())
            return false;
        auto release = clock.nsecsElapsed();
        bar->setSliderDown(false);
        QApplication::processEvents();
        fprintf(stderr, "release %lld us\n", (clock.nsecsElapsed() - release) / 1000);
        disconnect(connection);
        std::sort(frames.begin(), frames.end());
        fprintf(stderr,
                "drag: %d lines, %d viewport changes, p50=%lld us p95=%lld us max=%lld us, final %d/%d\n",
                count, changes, frames[45], frames[85], frames.last(), bar->value(), target);
        if (bar->value() != target || changes < 10 || changes > 92 || !bar->hasTracking())
            return false;
        e->highlight->refresh();e->highlight->waitForHighlight();
        auto visible=e->cursorForPosition(QPoint(1,e->clippedRows().first+1)).block();if(visible.layout()->formats().isEmpty()){fprintf(stderr,"scroll syntax not applied visible=%d\n",visible.blockNumber());return false;}
        bar->setValue(0);QApplication::processEvents();const auto targetBlock=e->document()->findBlockByNumber(count/2);const int position=targetBlock.position();
        e->extra={{position,position+3},{position+6,position+6}};e->paintCursors();if(!e->extraSelections().isEmpty())return false;
        const auto middle=int(qint64(count/2)*bar->maximum()/qMax(1,e->verticalScrollBar()->maximum()));
        bar->setValue(middle);QApplication::processEvents();auto shown=e->extraSelections();if(shown.size()!=1||shown[0].cursor.selectionStart()!=position){fprintf(stderr,"scroll selection projection at native=%d middle=%d size=%lld\n",e->verticalScrollBar()->value(),middle,(long long)shown.size());return false;}
        bar->setValue(0);QApplication::processEvents();if(!e->extraSelections().isEmpty())return false;
        bar->setValue(middle);QApplication::processEvents();return e->extraSelections().size()==1;
    }
    bool manyLinesSmoke() {
        QElapsedTimer elapsed;
        elapsed.start();
        add({}, QString("let value = 123; // sample text\n").repeated(300000), "large.rs");
        fprintf(stderr, "300k lines load: %lld ms\n", (long long)elapsed.elapsed());
        auto *e = current().editor;
        if (e->document()->blockCount() != 300001 || !e->toPlainText().endsWith("sample text\n"))
            return false;
        show();
        QApplication::processEvents();
        fprintf(stderr, "300k shown: %lld ms\n", (long long)elapsed.elapsed());
        e->highlight->overrideLanguage = "Rust";
        auto block = e->document()->findBlockByNumber(290000);
        e->highlight->viewportAt(block.position());
        e->highlight->refresh();
        e->highlight->waitForHighlight();
        fprintf(stderr, "300k highlighted: %lld ms\n", (long long)elapsed.elapsed());
        return !block.layout()->formats().isEmpty();
    }
    bool viewportSyntaxSmoke() {
        show();
        add({}, (QString("let value = 123; // ") + QString(1000, 'a') + "\n").repeated(9000), "large.rs");
        auto *e = current().editor;
        e->highlight->overrideLanguage = "Rust";
        e->highlight->refresh();
        e->highlight->waitForHighlight();
        if (e->document()->characterCount() <= 8 * 1024 * 1024)
            return false;
        auto block = e->document()->findBlockByNumber(8800);
        e->highlight->viewportAt(block.position());
        e->highlight->refresh();
        e->highlight->waitForHighlight();
        if (block.layout()->formats().isEmpty())
            return false;
        e->highlight->overrideLanguage = "Plain Text";
        e->highlight->refresh();
        e->highlight->waitForHighlight();
        return block.layout()->formats().isEmpty() && e->highlight->language == "Plain Text";
    }
    bool longLineHighlightSmoke(){
        const QString pattern=QStringLiteral("INFO 😀 sample ");
        const QString text=pattern.repeated(9000);
        const int far=int(pattern.size()*6500);
        auto colorAt=[](Editor &e,int pos){
            const auto block=e.document()->findBlock(pos);
            if(!block.isValid()||!block.layout())return QColor();
            for(const auto &f:block.layout()->formats())if(f.start<=pos-block.position()&&pos-block.position()<f.start+f.length&&f.format.hasProperty(QTextFormat::ForegroundBrush))return f.format.foreground().color();
            return QColor();
        };
        for(bool wrapped:{false,true}){
            Editor e;e.resize(650,280);
            e.setLineWrapMode(wrapped?QPlainTextEdit::WidgetWidth:QPlainTextEdit::NoWrap);
            e.highlight->path="synthetic.log";e.setPlainText(text);e.show();QApplication::processEvents();
            e.moveCursor(QTextCursor::Start);e.ensureCursorVisible();QApplication::processEvents();
            e.highlight->setPresented(true);e.highlight->refresh();e.highlight->waitForHighlight();
            if(e.document()->blockCount()!=1||!colorAt(e,0).isValid()||colorAt(e,far).isValid()||e.highlight->language!="Log")return false;
            // Real native scrollbar signals (no manual viewportAt call).
            QTextCursor cursor(e.document());cursor.setPosition(far);e.setTextCursor(cursor);e.ensureCursorVisible();QApplication::processEvents();
            // Giant-line viewport work is coalesced after native scrollbar
            // geometry. The document's top margin remains visible in the
            // unwrapped case: a point hit there would incorrectly return 0.
            QApplication::processEvents();
            const int visible=e.highlightViewportStart();
            const auto *bar=wrapped?e.verticalScrollBar():e.horizontalScrollBar();
            if(bar->value()<=0||visible<32768||visible>=text.size()||e.document()->findBlock(visible).position()!=0||text.at(visible).isLowSurrogate()){fprintf(stderr,"LONG_LINE wrong native viewport wrapped=%d scroll=%d visible=%d\n",wrapped,bar->value(),visible);return false;}
            if(!wrapped){
                // Explicitly invalidate the actual visible Qt layout, just
                // as an accepted syntax result does, then hit it before
                // the event loop has had a chance to repaint/rebuild lines.
                auto *layout=e.document()->firstBlock().layout();
                const auto original=layout->formats();
                auto changed=original;
                QTextCharFormat probe;probe.setForeground(QColor(31,112,217));
                changed.append({far,1,probe});layout->setFormats(changed);
                const int invalidated=layout->lineCount();
                const int hit=e.highlightViewportStart();
                if(hit<32768||hit>=text.size()||text.at(hit).isLowSurrogate()||layout->lineCount()<=0){
                    fprintf(stderr,"LONG_LINE lazy relayout failed before=%d hit=%d after=%d\n",invalidated,hit,layout->lineCount());return false;
                }
                layout->setFormats(original);
                const int restored=e.highlightViewportStart();
                if(restored<32768||restored>=text.size()||text.at(restored).isLowSurrogate())return false;
                fprintf(stderr,"LONG_LINE_LAZY_LAYOUT PASS before=%d hit=%d restored=%d after=%d\n",invalidated,hit,restored,layout->lineCount());
            }
            e.highlight->waitForHighlight();QApplication::processEvents();
            if(!e.highlight->revisionStyled()||!colorAt(e,far).isValid()){fprintf(stderr,"LONG_LINE far syntax missing wrapped=%d far=%d visible=%d\n",wrapped,far,visible);return false;}
            e.highlight->path="synthetic.ini";e.highlight->refresh();e.highlight->waitForHighlight();
            if(e.highlight->language!="INI"){fprintf(stderr,"LONG_LINE stale path language wrapped=%d\n",wrapped);return false;}
            e.highlight->setPresented(false);
            if(e.highlight->visualTimerActive())return false;
        }
        {
            // All three rows fit in the physical viewport. A short first
            // row cannot stand in for the horizontally distant giant rows,
            // and one giant's window must not erase the other's formats.
            Editor e;e.resize(650,280);e.setLineWrapMode(QPlainTextEdit::NoWrap);
            const QString header="short header\n";
            e.highlight->path="synthetic.log";e.setPlainText(header+text+"\n"+text);
            e.show();QApplication::processEvents();
            e.highlight->setPresented(true);e.highlight->refresh();e.highlight->waitForHighlight();
            const int firstFar=header.size()+far,secondFar=header.size()+text.size()+1+far;
            if(colorAt(e,firstFar).isValid()||colorAt(e,secondFar).isValid())return false;
            QTextCursor cursor(e.document());cursor.setPosition(firstFar);e.setTextCursor(cursor);e.ensureCursorVisible();
            QApplication::processEvents();QApplication::processEvents();
            std::array<int,4> positions{};
            const int count=e.highlightViewportPositions(positions);
            if(count!=3||positions[0]!=0||positions[1]<32768||
               positions[2]<header.size()+text.size()+32768){
                fprintf(stderr,"MULTI_GIANT wrong visible geometry count=%d anchors=%d,%d,%d\n",count,positions[0],positions[1],positions[2]);return false;
            }
            e.highlight->waitForHighlight();QApplication::processEvents();
            if(!e.highlight->revisionStyled()||e.highlight->multiViewportUnits()<=0||
               e.highlight->multiViewportUnits()>32768||!colorAt(e,firstFar).isValid()||!colorAt(e,secondFar).isValid()){
                fprintf(stderr,"MULTI_GIANT missing independent far syntax\n");return false;
            }
            // Shift both distant absolute positions without moving the
            // horizontal scrollbar; dispatch must recalculate its slices.
            const auto firstColor=colorAt(e,firstFar),secondColor=colorAt(e,secondFar);
            QTextCursor edit(e.document());edit.setPosition(0);edit.insertText("x");
            e.highlight->waitForHighlight();QApplication::processEvents();
            if(!e.highlight->revisionStyled()||colorAt(e,firstFar+1)!=firstColor||
               colorAt(e,secondFar+1)!=secondColor)return false;
            fprintf(stderr,"MULTI_GIANT_HIGHLIGHT PASS short first row, two distant visible giant rows and shifted positions\n");
        }
        {
            // Extensionless data: the first 32K consist only of a plain
            // header and padding. Distant visible slices identify Log from
            // actual text; an earlier Plain Text result must not lock them.
            Editor e;e.resize(650,280);e.setLineWrapMode(QPlainTextEdit::NoWrap);
            const QString header="ordinary header\n",padding(40000,QChar('x'));
            const QString giant=padding+text;
            e.highlight->path="synthetic";e.setPlainText(header+giant+"\n"+giant);
            e.show();QApplication::processEvents();e.highlight->setPresented(true);
            e.highlight->refresh();e.highlight->waitForHighlight();
            if(e.highlight->language!="Plain Text")return false;
            const int firstFar=header.size()+padding.size()+far,secondFar=header.size()+giant.size()+1+padding.size()+far;
            QTextCursor cursor(e.document());cursor.setPosition(firstFar);e.setTextCursor(cursor);e.ensureCursorVisible();
            QApplication::processEvents();QApplication::processEvents();
            e.highlight->waitForHighlight();QApplication::processEvents();
            if(e.highlight->language!="Log"||!e.highlight->revisionStyled()||
               !colorAt(e,firstFar).isValid()||!colorAt(e,secondFar).isValid()){
                fprintf(stderr,"MULTI_GIANT extensionless distant auto detection failed\n");return false;
            }
            // Explicit Plain Text remains authoritative for every slice.
            e.highlight->overrideLanguage="Plain Text";e.highlight->refresh();e.highlight->waitForHighlight();
            if(e.highlight->language!="Plain Text"||colorAt(e,firstFar).isValid()||
               colorAt(e,secondFar).isValid())return false;
            fprintf(stderr,"MULTI_GIANT_AUTO_LANGUAGE PASS plain initial slice, later detected Log, explicit Plain Text\n");
        }
        fprintf(stderr,"LONG_LINE_HIGHLIGHT PASS wrapped and horizontal native scrolling, UTF16, bounded ranges, source language\n");return true;
    }
    bool syntaxSmoke() {
        show();
        add({}, "{\n  \"name\": \"value\",\n  \"count\": 42\n}", "Scratch");
        auto *e = current().editor;
        e->highlight->refresh();
        e->highlight->waitForHighlight();
        QApplication::processEvents();
        if (e->highlight->language != "JSON" ||
            e->document()->findBlockByNumber(1).layout()->formats().isEmpty())
            return false;
        if (qEnvironmentVariableIsSet("MYTED_SYNTAX_SCREENSHOT"))
            grab().save(qEnvironmentVariable("MYTED_SYNTAX_SCREENSHOT"));
        return true;
    }
    bool historyGraphSmoke() {
        Editor syntax;
        syntax.highlight->overrideLanguage = "Rust";
        syntax.setPlainText("let first = 1;\nlet middle = 2;\nlet last = 3;");
        syntax.highlight->refresh();
        syntax.highlight->waitForHighlight();
        auto first = syntax.document()->firstBlock();
        auto last = syntax.document()->lastBlock();
        auto firstFormats = first.layout()->formats(), lastFormats = last.layout()->formats();
        if (firstFormats.isEmpty() || lastFormats.isEmpty())
            return false;
        QTextCursor edit(syntax.document()->findBlockByNumber(1));
        edit.insertText("// ");
        auto changed = syntax.toPlainText();
        syntax.undo();
        if (syntax.toPlainText() != "let first = 1;\nlet middle = 2;\nlet last = 3;" ||
            syntax.document()->firstBlock().layout()->formats() != firstFormats ||
            syntax.document()->lastBlock().layout()->formats() != lastFormats)
            return false;
        syntax.redo();
        if (syntax.toPlainText() != changed ||
            syntax.document()->firstBlock().layout()->formats() != firstFormats ||
            syntax.document()->lastBlock().layout()->formats() != lastFormats)
            return false;
        show();
        add({}, "Initial text", "History test");
        auto *e = current().editor;
        e->moveCursor(QTextCursor::End);
        e->insertPlainText(" A");
        e->undo();
        e->moveCursor(QTextCursor::End);
        e->insertPlainText(" B");
        auto *dock = qobject_cast<QDockWidget *>(historyGraph->parentWidget());
        if (!dock)
            return false;
        e->showHistory(dock, historyGraph);
        QApplication::processEvents();
        if (qEnvironmentVariableIsSet("MYTED_HISTORY_SCREENSHOT"))
            grab().save(qEnvironmentVariable("MYTED_HISTORY_SCREENSHOT"));
        if(historyGraph->count()!=3||historyGraph->parentRow(1)!=0||historyGraph->parentRow(2)!=0||historyGraph->hit(historyGraph->viewportPoint(1))!=1)return false;
        auto at=historyGraph->viewportPoint(1);QMouseEvent jump(QEvent::MouseButtonDblClick,at,at,Qt::LeftButton,Qt::LeftButton,Qt::NoModifier);QApplication::sendEvent(historyGraph->viewport(),&jump);
        if(e->toPlainText()!="Initial text A")return false;
        // Leave the dock logically open while the window is hidden. Neither
        // a hidden edit nor a current-tab change may import presentation
        // rows; the latest active tab catches up once actually exposed.
        const auto imports=historyGraph->rowsImported(),refreshes=historyGraph->refreshCount();
        hide();QApplication::processEvents();
        e->moveCursor(QTextCursor::End);e->insertPlainText(" hidden");
        add({}, "Second root", "Hidden history tab");
        auto *second=current().editor;
        second->moveCursor(QTextCursor::End);second->insertPlainText(" updated");
        QApplication::processEvents();
        if(historyGraph->rowsImported()!=imports||historyGraph->refreshCount()!=refreshes||
           historyRefresh->isActive()||!historyDeferred){
            fprintf(stderr,"HISTORY_EXPOSURE hidden mutation/tab change refreshed graph\n");return false;
        }
        show();
        QElapsedTimer exposure;exposure.start();
        while(exposure.elapsed()<1000&&(!historyExposed()||historyDeferred||historyGraph->count()!=2)){
            QApplication::processEvents();QThread::msleep(1);
        }
        if(!historyExposed()||historyDeferred||historyGraph->count()!=2||
           historyGraph->activeRevision()!=1||historyGraph->rowsImported()!=imports+2||
           historyRefresh->isActive()){
            fprintf(stderr,"HISTORY_EXPOSURE graph did not catch up exactly once\n");return false;
        }
        dock->hide();if(historyGraph->count()!=0||historyRefresh->isActive())return false;
        fprintf(stderr,"HISTORY_EXPOSURE PASS hidden mutation/tab change, exposed catchup and dock release\n");
        return true;
    }
    bool literalSearchPerfSmoke(){
        const QString text=QString("alpha beta gamma Delta 1234567890 ").repeated(300000);
        const Search re("Delta",false,true,false);
        auto baseline=[&](Search::Mode mode){
            SearchResult result;
            auto source=text.toUtf8(),query=re.pattern.toUtf8();
            search_run({source.constData(),size_t(source.size())},{query.constData(),size_t(query.size())},
                2,mode,0,0,{nullptr,0},&result,[](void *ctx,int count,const int *ranges,size_t n,const char *,size_t){
                    auto &out=*static_cast<SearchResult*>(ctx);out.count=count;
                    if(n)out.ranges=QList<int>(ranges,ranges+n);
                });
            return result;
        };
        for(auto mode:{Search::Count,Search::Next,Search::Previous,Search::All}){
            QList<qint64> before,after;
            for(int i=0;i<5;++i){
                QElapsedTimer t;t.start();auto old=baseline(mode);before.append(t.nsecsElapsed()/1000);
                t.restart();auto now=re.run(text,mode);after.append(t.nsecsElapsed()/1000);
                if(old.count!=now.count||old.ranges!=now.ranges)return false;
            }
            std::sort(before.begin(),before.end());std::sort(after.begin(),after.end());
            fprintf(stderr,"Literal search mode %d: old %lld us, direct UTF16 %lld us on %lld units\n",int(mode),(long long)before[2],(long long)after[2],(long long)text.size());
        }
        // Measure the actual editor path too: the previous synchronous search
        // copied the retained UTF16 history into a QString before searching.
        show();add({},text.left(2*1024*1024),"Search borrow benchmark");
        auto *editor=current().editor;
        QList<qint64> copy,borrow;
        for(int i=0;i<9;++i){
            QElapsedTimer t;t.start();auto old=re.run(editor->searchSnapshot(),Search::Next);copy.append(t.nsecsElapsed()/1000);
            t.restart();auto now=editor->searchCurrent(re,Search::Next);borrow.append(t.nsecsElapsed()/1000);
            if(old.count!=now.count||old.ranges!=now.ranges)return false;
        }
        std::sort(copy.begin(),copy.end());std::sort(borrow.begin(),borrow.end());
        fprintf(stderr,"Actual editor next match: snapshot %lld us, borrowed %lld us\n",(long long)copy[4],(long long)borrow[4]);
        // Malformed Qt UTF16 retains the conversion path's exact results.
        for(auto malformed:{QString("Delta")+QChar(0xd800),QString(QChar(0xd800))+QString("Delta"),QString(QChar(0xdc00))+QString("?")}){
            for(auto query:{QString("Delta"),QString("?"),QString(QChar(0xd800))}){
                const Search literal(query,false,true,false);
                for(auto mode:{Search::Count,Search::Next,Search::Previous,Search::All}){
                    auto source=malformed.toUtf8(),pat=query.toUtf8();SearchResult old;
                    search_run({source.constData(),size_t(source.size())},{pat.constData(),size_t(pat.size())},2,mode,0,0,{nullptr,0},&old,[](void *ctx,int count,const int *ranges,size_t n,const char *,size_t){auto &r=*static_cast<SearchResult*>(ctx);r.count=count;if(n)r.ranges=QList<int>(ranges,ranges+n);});
                    auto now=literal.run(malformed,mode);if(old.count!=now.count||old.ranges!=now.ranges)return false;
                }
            }
        }
        return true;
    }
    bool metadataCheckpointSmoke(){
        const auto stateRoot=qEnvironmentVariable("XDG_STATE_HOME");
        if(stateRoot.isEmpty())return false;
        const auto base=QDir(stateRoot).filePath("myted/session.json");
        auto statPath=[&](struct stat &s){return ::stat(QFile::encodeName(base).constData(),&s)==0;};
        auto same=[](const struct stat&a,const struct stat&b) {
            return a.st_dev==b.st_dev&&a.st_ino==b.st_ino&&a.st_size==b.st_size&&
                   a.st_mtim.tv_sec==b.st_mtim.tv_sec&&a.st_mtim.tv_nsec==b.st_mtim.tv_nsec;
        };
        show();
        add({},"second","Other tab");
        add({},"one two three","Metadata checkpoint");
        if(!persist())return false;
        const auto active=stack->currentIndex();
        struct stat before{},unchanged{},after{};
        if(!statPath(before))return false;
        preference("lineNumbers",prefs.lineNumbers);
        setSyntaxOverride(current().editor->highlight->overrideLanguage);
        if(!renameScratch(active," Metadata checkpoint ")||timer.isActive()||!statPath(unchanged)||!same(before,unchanged))return false;
        const auto beforeZoom=prefs.fontSize;
        const bool larger=beforeZoom<20;
        preference(larger?"larger":"smaller");
        preference(larger?"larger":"smaller");
        if(prefs.fontSize!=beforeZoom+(larger?2:-2)||contentPending||!timer.isActive()||timer.remainingTime()<1000||
           !statPath(unchanged)||!same(before,unchanged))return false;
        // Existing-tab switching should reset only metadata debounce, not
        // admit content-rate recovery writes or block the GUI.
        tabs->setCurrentIndex(active-1);
        tabs->setCurrentIndex(active);
        if(contentPending||!timer.isActive()||timer.remainingTime()<1000||!statPath(unchanged)||!same(before,unchanged))return false;
        QDeadlineTimer deadline(5000);
        while((timer.isActive()||writePoll.isActive())&&!deadline.hasExpired()){
            QApplication::processEvents();QThread::msleep(2);
        }
        QFile saved(base);
        if(timer.isActive()||writePoll.isActive()||!statPath(after)||same(before,after)||!saved.open(QIODevice::ReadOnly))return false;
        const auto committed=QJsonDocument::fromJson(saved.readAll()).object();
        if(committed["fontSize"].toInt()!=prefs.fontSize||committed["active"].toInt()!=active)return false;
        auto *e=current().editor;for(int i=0;i<20;++i){e->moveCursor(i%2?QTextCursor::Start:QTextCursor::End);}
        if(contentPending||!timer.isActive()||timer.remainingTime()<1000)return false;
        e->insertPlainText(" edit");if(!contentPending||timer.remainingTime()>275)return false;
        e->moveCursor(QTextCursor::Start);if(timer.remainingTime()>275)return false;
        tabs->setCurrentIndex(active-1);
        if(!contentPending||timer.remainingTime()>275)return false;
        tabs->setCurrentIndex(active);
        if(!persist()||timer.isActive()||contentPending)return false;
        fprintf(stderr,"MYTED_METADATA_WRITE_COALESCING_PASS\n");
        return true;
    }
    bool saveAllCheckpointSmoke(){
        const auto stateRoot=qEnvironmentVariable("XDG_STATE_HOME");
        if(stateRoot.isEmpty())return false;
        const auto base=QDir(stateRoot).filePath("myted/session.json");
        const auto patch=QDir(stateRoot).filePath("myted/session.patch");
        auto statPath=[](const QString &p,struct stat &s){return ::stat(QFile::encodeName(p).constData(),&s)==0;};
        auto same=[](const struct stat&a,const struct stat&b){
            return a.st_dev==b.st_dev&&a.st_ino==b.st_ino&&a.st_size==b.st_size&&
                   a.st_mtim.tv_sec==b.st_mtim.tv_sec&&a.st_mtim.tv_nsec==b.st_mtim.tv_nsec;
        };
        auto settle=[&]{
            QDeadlineTimer deadline(5000);
            while((timer.isActive()||writePoll.isActive())&&!deadline.hasExpired()){
                QApplication::processEvents();QThread::msleep(2);
            }
            return !timer.isActive()&&!writePoll.isActive()&&!contentPending;
        };
        auto jsonAt=[](const QString &path){
            QFile f(path);
            return f.open(QIODevice::ReadOnly)?QJsonDocument::fromJson(f.readAll()).object():QJsonObject{};
        };
        QAction *saveAll=nullptr;
        for(auto *a:actions())if(a->text()=="Save all"&&a->shortcut()==QKeySequence("Ctrl+Alt+S")){
            if(saveAll)return false;
            saveAll=a;
        }
        if(!saveAll)return false;
        show();add({},"clean","Save all checkpoint");
        if(!persist()||!settle()||QFileInfo::exists(patch))return false;
        for(const auto &d:docs)if(d.editor->document()->isModified())return false;
        struct stat before{},after{};
        if(!statPath(base,before))return false;
        saveAll->trigger();
        const bool admitted=timer.isActive()||writePoll.isActive()||contentPending;
        const bool settled=settle();
        const bool wrotePatch=QFileInfo::exists(patch);
        if(admitted||!settled||wrotePatch||!statPath(base,after)||!same(before,after)){
            fprintf(stderr,"SAVE_ALL_CLEAN FAIL admitted=%d patch=%d settled=%d\n",admitted,wrotePatch,settled);
            return false;
        }
        fprintf(stderr,"SAVE_ALL_CLEAN PASS no timer, patch or base replacement\n");

        // A real pending view change must not be discarded or accelerated.
        current().editor->moveCursor(QTextCursor::End);
        if(contentPending||!timer.isActive()||timer.remainingTime()<1000)return false;
        const auto viewRemaining=timer.remainingTime();
        saveAll->trigger();
        if(contentPending||!timer.isActive()||timer.remainingTime()>viewRemaining+10||!settle())return false;

        QTemporaryDir fixture;
        if(!fixture.isValid())return false;
        auto write=[](const QString &p,const QByteArray &bytes){
            QFile f(p);
            return f.open(QIODevice::WriteOnly|QIODevice::Truncate)&&f.write(bytes)==bytes.size();
        };
        auto read=[](const QString &p){QFile f(p);return f.open(QIODevice::ReadOnly)?f.readAll():QByteArray{};};
        const auto first=fixture.filePath("save-all-a.txt"),second=fixture.filePath("save-all-b.txt");
        if(!write(first,"one\n")||!write(second,"two\n")||!openPath(first))return false;
        const auto firstIndex=stack->currentIndex();auto *a=current().editor;
        if(!openPath(second))return false;
        const auto secondIndex=stack->currentIndex();auto *b=current().editor;
        a->moveCursor(QTextCursor::End);a->insertAll("A");
        b->moveCursor(QTextCursor::End);b->insertAll("B");
        b->selectMatches({{2,0},{3,3}});
        if(!a->document()->isModified()||!b->document()->isModified())return false;
        saveAll->trigger();
        // Both files were saved, and the final successful save checkpoint
        // already contains the original active tab. No follow-up is needed.
        if(current().editor!=b||a->document()->isModified()||b->document()->isModified()||
           b->textCursor().anchor()!=2||b->textCursor().position()!=0||b->extra.size()!=1||
           b->extra.front().anchor!=3||b->extra.front().pos!=3||
           read(first)!="one\nA"||read(second)!="two\nB"||contentPending||timer.isActive()||
           writePoll.isActive()||QFileInfo::exists(patch)||jsonAt(base)["active"].toInt(-1)!=secondIndex)return false;
        fprintf(stderr,"SAVE_ALL_DURABLE PASS both files saved, active selection retained, no duplicate checkpoint\n");

        // One successful save in a different tab persists that tab first.
        // Restoring the earlier active tab needs only the view debounce.
        const int bEnd=b->document()->characterCount()-1;
        b->selectMatches({{bEnd,bEnd}});
        b->insertAll("2");
        tabs->setCurrentIndex(firstIndex);a->selectMatches({{0,2}});
        saveAll->trigger();
        if(current().editor!=a||a->textCursor().anchor()!=0||a->textCursor().position()!=2||
           read(second)!="two\nB2"||b->document()->isModified()||contentPending||
           !timer.isActive()||timer.remainingTime()<1000||writePoll.isActive()||
           QFileInfo::exists(patch)||jsonAt(base)["active"].toInt(-1)!=secondIndex||
           !statPath(base,before)||!settle()||!statPath(base,after)||!same(before,after)||
           jsonAt(patch)["active"].toInt(-1)!=firstIndex)return false;
        fprintf(stderr,"SAVE_ALL_RESTORE PASS view-only checkpoint restores original active tab\n");

        // Cancel an actual conflict in the second tab while a new edit
        // has pending recovery. The original active selection and urgent
        // pending checkpoint must survive; no external file is overwritten.
        b->moveCursor(QTextCursor::End);b->insertAll(" pending");
        if(!b->document()->isModified()||!contentPending||!timer.isActive()||
           !write(second,"external\n"))return false;
        bool canceled=false;
        QTimer cancel;cancel.setSingleShot(true);
        connect(&cancel,&QTimer::timeout,this,[&]{
            if(auto *box=qobject_cast<QMessageBox*>(QApplication::activeModalWidget())){
                if(box->windowTitle()=="File changed"){
                    if(auto *button=box->button(QMessageBox::Cancel)){canceled=true;button->click();return;}
                }
                box->reject();
            }
        });
        const auto pendingRemaining=timer.remainingTime();
        cancel.start(0);saveAll->trigger();cancel.stop();
        if(!canceled||current().editor!=a||a->textCursor().anchor()!=0||a->textCursor().position()!=2||
           !b->document()->isModified()||read(second)!="external\n"||!contentPending||
           !timer.isActive()||timer.remainingTime()>pendingRemaining+10||!settle())return false;
        const auto recovered=jsonAt(patch);
        const auto recoveredDocs=recovered["documents"].toArray();
        if(recovered["active"].toInt(-1)!=firstIndex||secondIndex>=recoveredDocs.size()||
           recoveredDocs.at(secondIndex).toObject()["dirty"]!=true)return false;
        fprintf(stderr,"SAVE_ALL_FAILURE PASS conflict canceled, dirty checkpoint retained\n");
        return true;
    }
    bool recoveryWritePerf() {
        const bool small=qEnvironmentVariableIsSet("MYTED_RECOVERY_WRITE_SMALL");
        const int units=small?512:16*1024*1024;
        const int edits=small?256:512;
        QTemporaryDir dir;
        const auto stateRoot=qEnvironmentVariable("XDG_STATE_HOME");
        if(!dir.isValid()||stateRoot.isEmpty())return false;
        const auto path=dir.filePath("write-budget.txt");
        QString initial=QStringLiteral("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\n").repeated((units+64)/65);
        initial.truncate(units);
        const auto originalBytes=initial.toUtf8();
        QFile file(path);
        if(!file.open(QIODevice::WriteOnly)||file.write(originalBytes)!=originalBytes.size())return false;
        file.close();
        auto statPath=[](const QString &p,struct stat &s){return ::stat(QFile::encodeName(p).constData(),&s)==0;};
        auto sameVersion=[](const struct stat &a,const struct stat &b) {
            return a.st_dev==b.st_dev&&a.st_ino==b.st_ino&&a.st_size==b.st_size&&
                   a.st_mtim.tv_sec==b.st_mtim.tv_sec&&a.st_mtim.tv_nsec==b.st_mtim.tv_nsec;
        };
        auto processBytes=[]() -> quint64 {
            QFile f("/proc/self/io");
            if(!f.open(QIODevice::ReadOnly))return 0;
            for(const auto &line:f.readAll().split('\n'))
                if(line.startsWith("write_bytes:"))return line.mid(12).trimmed().toULongLong();
            return 0;
        };
        struct stat sourceBefore{},sourceAfter{};
        if(!statPath(path,sourceBefore))return false;
        show();openPath(path);
        auto *editor=current().editor;
        if(current().largeSize||editor->toPlainText()!=initial)return false;
        editor->moveCursor(QTextCursor::End);
        editor->insertAll("A");editor->insertAll("B");editor->undo();editor->insertAll("C");
        QString expected=initial+QStringLiteral("AC");
        if(editor->document()->toPlainText()!=expected||editor->toPlainText()!=expected)return false;
        add({},"small","Budget second tab",true);
        auto *second=current().editor;
        QString secondExpected="small";
        second->moveCursor(QTextCursor::End);
        if(!persist())return false;
        const auto base=QDir(stateRoot).filePath("myted/session.json");
        const auto patch=QDir(stateRoot).filePath("myted/session.patch");
        struct stat basePrevious{},patchPrevious{};
        if(!statPath(base,basePrevious))return false;
        bool patchExisted=statPath(patch,patchPrevious);
        const auto firstBaseBytes=quint64(basePrevious.st_size);
        const auto ioBefore=processBytes();
        quint64 committed=0,peakPatch=0;
        int fullWrites=0,patchWrites=0,firstFull=-1;
        QList<qint64> guiTimes,writerTimes;
        for(int step=1;step<=edits;++step) {
            editor->insertAll("x");expected.append(QChar('x'));
            if(step%16==0){second->insertAll("y");secondExpected.append(QChar('y'));}
            // Touch a revision in the persisted prefix, then return to the
            // typing branch. Its cursor/preferred update must survive a patch.
            if(step==edits/2) {
                editor->jumpHistory(1);
                editor->moveCursor(QTextCursor::Start);
                editor->jumpHistory(3+step);
            }
            if(step==3*edits/4) {
                editor->jumpHistory(3+step-16);
                expected.chop(16);
                editor->moveCursor(QTextCursor::End);
                editor->insertAll("z");expected.append(QChar('z'));
            }
            if(step%4!=0)continue;
            QElapsedTimer elapsed;elapsed.start();
            if(!persist(true))return false;
            guiTimes.append(elapsed.nsecsElapsed()/1000);
            QDeadlineTimer deadline(15000);
            int result=1;
            while(result==1&&!deadline.hasExpired()) {
                result=workspace_poll(model.get());
                if(result==1)QThread::msleep(1);
            }
            writePoll.stop();
            if(result!=0)return false;
            writerTimes.append(elapsed.nsecsElapsed()/1000);
            struct stat baseNow{},patchNow{};
            if(!statPath(base,baseNow))return false;
            const bool patchExists=statPath(patch,patchNow);
            if(!sameVersion(basePrevious,baseNow)) {
                if(patchExists)return false;
                ++fullWrites;
                if(firstFull<0)firstFull=step;
                committed+=quint64(baseNow.st_size);
            } else {
                if(!patchExists||(patchExisted&&sameVersion(patchPrevious,patchNow)))return false;
                ++patchWrites;
                committed+=quint64(patchNow.st_size);
                peakPatch=qMax(peakPatch,quint64(patchNow.st_size));
            }
            basePrevious=baseNow;patchPrevious=patchNow;patchExisted=patchExists;
        }
        const auto ioAfter=processBytes();
        if(!statPath(path,sourceAfter)||!sameVersion(sourceBefore,sourceAfter)||
           !file.open(QIODevice::ReadOnly)||file.readAll()!=originalBytes)return false;
        file.close();
        if(editor->toPlainText()!=expected||editor->document()->toPlainText()!=expected||
           second->toPlainText()!=secondExpected||second->document()->toPlainText()!=secondExpected)return false;
        const auto tree=editor->historyJson(),secondTree=second->historyJson();
        if(tree["nodes"].toArray().size()!=edits+5)return false;
        auto summary=[](QList<qint64> values,int percentile) {
            std::sort(values.begin(),values.end());
            return values.at(qMin(values.size()-1,values.size()*percentile/100));
        };
        fprintf(stderr,"recovery %s %d edits %d full/%d patch first_full=%d base=%llu committed=%llu peak_patch=%llu proc_write_bytes=%llu GUI_p50/p95/max=%lld/%lld/%lld us writer_p50/p95/max=%lld/%lld/%lld us\n",
            small?"small":"large",edits,fullWrites,patchWrites,firstFull,(unsigned long long)firstBaseBytes,
            (unsigned long long)committed,(unsigned long long)peakPatch,(unsigned long long)(ioAfter>=ioBefore?ioAfter-ioBefore:0),
            (long long)summary(guiTimes,50),(long long)summary(guiTimes,95),(long long)summary(guiTimes,100),
            (long long)summary(writerTimes,50),(long long)summary(writerTimes,95),(long long)summary(writerTimes,100));
        // The same real startup replay must restore the dirty source and
        // second tab, all branches, and pre-checkpoint cursor changes.
        QtChecks resumed;
        Editor *restored=nullptr,*restoredSecond=nullptr;
        for(auto &doc:resumed.docs) {
            if(doc.path==QFileInfo(path).canonicalFilePath())restored=doc.editor;
            if(doc.name=="Budget second tab")restoredSecond=doc.editor;
        }
        if(!restored||!restoredSecond||!restored->document()->isModified()||
           restored->document()->toPlainText()!=expected||restored->toPlainText()!=expected||
           restoredSecond->toPlainText()!=secondExpected||restored->historyJson()!=tree||
           restoredSecond->historyJson()!=secondTree)return false;
        for(int target:{1,2,3,tree["current"].toInt()}) {
            restored->jumpHistory(target);
            const auto wanted=target==1?initial+"A":target==2?initial+"AB":target==3?initial+"AC":expected;
            if(restored->document()->toPlainText()!=wanted||restored->toPlainText()!=wanted||
               (target==1&&restored->textCursor().position()!=0))return false;
        }
        resumed.timer.stop();resumed.writePoll.stop();timer.stop();
        return true;
    }
    bool graphTopologyPerf() {
        // Fixed timestamps and identical public native history/graph calls
        // make the fixture bit-comparable across C++ and Rust graph owners.
        std::unique_ptr<void,decltype(&history_free)> model(history_new(),history_free);
        QObject owner;
        const int cursors[2]={0,0};
        constexpr int revisions=10000;
        constexpr auto stamp="2026-12-23T12:34:56Z";
        auto record=[&](ushort ch,int pos){return history_record(model.get(),&ch,1,pos,pos<0?0:1,1,stamp,cursors,1);};
        auto jump=[&](int index){
            HistoryJump result{};
            if(!history_jump(model.get(),index,cursors,1,nullptr,0,&result))return false;
            take(result.state);return true;
        };
        if(!record('A',-1))return false;
        for(int i=0;i<revisions;++i)if(!record(i%2?'A':'B',0))return false;
        if(!jump(0)||!record('C',0)||!jump(revisions/2)||!record('D',0))return false;
        history_saved(model.get());
        HistoryGraph graph;
        graph.resize(420,500);
        graph.show();QApplication::processEvents();
        const auto font=QFontDatabase::systemFont(QFontDatabase::FixedFont);
        const auto colors=graph.palette();
        auto allocated=[](){const auto m=mallinfo2();return quint64(m.uordblks)+quint64(m.hblkhd);};
        auto sync=[&](){graph.sync(&owner,1,model.get(),font,colors,true);};
        QElapsedTimer clock;const auto empty=allocated();clock.start();sync();QApplication::processEvents();
        auto build=clock.nsecsElapsed()/1000;const auto populated=allocated();
        const int last=revisions+2;
        if(graph.count()!=size_t(last+1)||graph.activeRevision()!=last||graph.savedRevision()!=last||
           graph.parentRow(0)!=-1||graph.parentRow(revisions+1)!=0||graph.parentRow(last)!=revisions/2||
           graph.worldPoint(revisions+1).x()!=graph.worldPoint(0).x()+20||
           graph.worldPoint(last).x()!=graph.worldPoint(0).x()+40||
           graph.rowLabel(last)!=QString::number(last)+"   12:34:56  saved")return false;
        for(int i=1;i<=revisions;++i)if(graph.parentRow(i)!=i-1||graph.worldPoint(i).x()!=graph.worldPoint(0).x())return false;
        auto *bar=graph.verticalScrollBar();
        const auto imports=graph.rowsImported(),refresh=graph.refreshCount(),paints=graph.paintCount();
        auto noopBytes=allocated();clock.restart();for(int i=0;i<100000;++i)sync();
        const auto noop=clock.nsecsElapsed()/1000;
        QApplication::processEvents();const auto noopAfter=allocated();
        if(graph.rowsImported()!=imports||graph.refreshCount()!=refresh||graph.paintCount()!=paints)return false;
        QList<qint64> samples;samples.reserve(240);
        quint64 crossing=0;
        const auto scrollBefore=allocated();
        for(int i=0;i<240;++i){
            auto start=clock.nsecsElapsed();
            graph.resize(230+(i%20)*12,500);
            bar->setValue(int(qint64(bar->maximum())*(i*37%240)/239));
            QApplication::processEvents();samples.append((clock.nsecsElapsed()-start)/1000);
            if(graph.paintedRows()>graph.viewport()->height()/29+6)return false;
            crossing+=graph.crossingEdges();
        }
        const auto scrollAfter=allocated();
        if(!crossing||graph.rowsImported()!=imports||graph.refreshCount()!=refresh)return false;
        // Capture exact viewport pixels outside the timed loop. Includes
        // crossing edges, markers, saved/current labels and clipping.
        QCryptographicHash pixels(QCryptographicHash::Sha256);
        graph.resize(420,500);
        for(int part:{0,1,2,3,4,5}){
            bar->setValue(int(qint64(bar->maximum())*part/5));graph.viewport()->update();
            QApplication::processEvents();
            const auto image=graph.viewport()->grab().toImage().convertToFormat(QImage::Format_ARGB32);
            for(int y=0;y<image.height();++y)pixels.addData(QByteArrayView(reinterpret_cast<const char*>(image.constScanLine(y)),image.width()*4));
        }
        if(!jump(revisions/2)||!record('E',0))return false;
        sync();QApplication::processEvents();
        if(graph.rowsImported()!=imports+1||graph.parentRow(last+1)!=revisions/2||
           graph.savedRevision()!=last||graph.activeRevision()!=last+1||
           graph.hit(graph.viewportPoint(last+1))!=last+1)return false;
        if(!jump(0))return false;
        sync();QApplication::processEvents();
        if(graph.rowsImported()!=imports+1||graph.activeRevision()!=0||graph.savedRevision()!=last)return false;
        int activated=-1;graph.activate=[&](int i){activated=i;};
        const auto at=graph.viewportPoint(0);
        QMouseEvent click(QEvent::MouseButtonDblClick,at,at,Qt::LeftButton,Qt::LeftButton,Qt::NoModifier);
        QApplication::sendEvent(graph.viewport(),&click);
        if(activated!=0)return false;
        graph.clear();QApplication::processEvents();const auto cleared=allocated();
        if(graph.count()!=0||graph.activeRevision()!=-1||graph.savedRevision()!=-1||graph.hit(at)!=-1)return false;
        std::sort(samples.begin(),samples.end());
        fprintf(stderr,"Graph topology %d rows build=%lldus noops100k=%lldus scroll+resize p50/p95/max=%lld/%lld/%lldus crossing=%llu heap empty/populated/cleared=%llu/%llu/%llu noop=%llu/%llu scroll=%llu/%llu pixels=%s\n",
            last+1,(long long)build,(long long)noop,(long long)samples[120],(long long)samples[228],(long long)samples.last(),
            (unsigned long long)crossing,(unsigned long long)empty,(unsigned long long)populated,(unsigned long long)cleared,
            (unsigned long long)noopBytes,(unsigned long long)noopAfter,(unsigned long long)scrollBefore,(unsigned long long)scrollAfter,
            pixels.result().toHex().constData());
        return true;
    }
    bool rootSeedSmoke() {
        Editor e;e.highlight->overrideLanguage="Plain Text";
        const auto cases=QList<QString>{QString(),QStringLiteral("one\r\ntwo\rthree\n"),
            QStringLiteral("first\u2028second\u2029third\u00a0fourth"),
            QStringLiteral("😀 e\u0301 \u4e00\n"),
            QString::fromUtf16(u"embedded\0null",13)};
        auto raw=[](const Editor &ed){auto v=ed.document()->toRawText();v.replace(QChar::ParagraphSeparator,'\n');return v;};
        auto equalHistory=[&](Editor &ed,const QString &expected){
            size_t n=0;const auto *data=history_text(ed.view().history,&n);
            return n==size_t(expected.size())&&(n==0||std::memcmp(data,expected.utf16(),n*sizeof(ushort))==0);
        };
        for(const auto &input:cases){
            e.setPlainText(input);
            auto initial=raw(e);
            if(!equalHistory(e,initial)||e.historyJson()["nodes"].toArray().size()!=1)return false;
            e.markSaved();e.moveCursor(QTextCursor::End);e.insertPlainText("A😀");
            auto first=raw(e);
            if(!equalHistory(e,first)||!e.document()->isModified())return false;
            e.undo();if(raw(e)!=initial||!equalHistory(e,initial)||e.document()->isModified())return false;
            e.moveCursor(QTextCursor::End);e.insertPlainText("B");
            auto second=raw(e);
            if(!equalHistory(e,second))return false;
            auto tree=e.historyJson();
            if(tree["nodes"].toArray().size()!=3)return false;
            Editor restored;restored.highlight->overrideLanguage="Plain Text";
            restored.setPlainText(second);restored.loadHistory(tree);
            restored.jumpHistory(1);if(raw(restored)!=first||!equalHistory(restored,first))return false;
            restored.jumpHistory(2);if(raw(restored)!=second||!equalHistory(restored,second))return false;
            restored.undo();if(raw(restored)!=initial||!equalHistory(restored,initial))return false;
        }
        fprintf(stderr,"ROOT_SEED_SMOKE normalized root/edit/undo/branch/recovery PASS\n");return true;
    }
    bool historyPerfSmoke() {
        show();add({},"A","History perf");auto *e=current().editor;e->highlight->overrideLanguage="Plain Text";
        constexpr int revisions=10000;QTextCursor c(e->document());
        for(int i=0;i<revisions;++i){c.select(QTextCursor::Document);c.insertText(i%2?"A":"B");}
        e->jumpHistory(0);c=QTextCursor(e->document());c.select(QTextCursor::Document);c.insertText("branch");
        auto *dock=qobject_cast<QDockWidget*>(historyGraph->parentWidget());if(!dock)return false;
        QElapsedTimer clock;clock.start();e->showHistory(dock,historyGraph);QApplication::processEvents();const auto buildUs=clock.nsecsElapsed()/1000;
        if(historyGraph->count()!=revisions+2||historyGraph->parentRow(revisions+1)!=0)return false;
        const auto imports=historyGraph->rowsImported(),refresh=historyGraph->refreshCount();QList<qint64> steps;
        auto *bar=historyGraph->verticalScrollBar();
        for(int i=0;i<120;++i){const auto start=clock.nsecsElapsed();bar->setValue(int(qint64(bar->maximum())*(i*37%120)/119));resizeDocks({dock},{230+(i%20)*12},Qt::Horizontal);QApplication::processEvents();steps.append((clock.nsecsElapsed()-start)/1000);if(historyGraph->paintedRows()>historyGraph->viewport()->height()/29+6)return false;}
        bar->setValue(bar->maximum()/2);historyGraph->viewport()->update();QApplication::processEvents();if(historyGraph->crossingEdges()<1)return false;
        if(imports!=historyGraph->rowsImported()||refresh!=historyGraph->refreshCount()||historyRefresh->isActive())return false;
        std::sort(steps.begin(),steps.end());fprintf(stderr,"History %zu revisions: build %lld us, resize+scroll p50=%lld us p95=%lld us max=%lld us, visible rows=%d edges=%d crossing=%d; no graph rebuild\n",historyGraph->count(),(long long)buildUs,(long long)steps[60],(long long)steps[114],(long long)steps.last(),historyGraph->paintedRows(),historyGraph->paintedEdges(),historyGraph->crossingEdges());
        // Baseline uses the previous scene structure and identical node set.
        QGraphicsScene scene;QGraphicsView old(&scene);old.resize(420,500);old.setRenderHint(QPainter::Antialiasing);old.setAlignment(Qt::AlignTop|Qt::AlignLeft);clock.restart();
        for(int i=0;i<int(historyGraph->count());++i){int parent=historyGraph->parentRow(i);if(parent>=0){auto a=historyGraph->worldPoint(parent),b=historyGraph->worldPoint(i);QPainterPath path(a);path.cubicTo(a.x(),b.y()-12,b.x(),a.y()+12,b.x(),b.y());scene.addPath(path,QPen(QColor("#8293a5"),1.5));}}
        for(int i=0;i<int(historyGraph->count());++i){auto pt=historyGraph->worldPoint(i);QPainterPath marker;marker.addRoundedRect(QRectF(-4,-4,8,8),1.5,1.5);auto *item=scene.addPath(marker,QPen(Qt::NoPen),palette().midlight());item->setPos(pt);auto *label=scene.addSimpleText(historyGraph->rowLabel(i));label->setFont(e->font());label->setPos(historyGraph->labelsLeft(),pt.y()-label->boundingRect().height()/2);}
        scene.setSceneRect(scene.itemsBoundingRect().adjusted(-8,-8,8,8));old.show();QApplication::processEvents();const auto oldBuild=clock.nsecsElapsed()/1000;
        QList<qint64> before;auto *ob=old.verticalScrollBar();for(int i=0;i<120;++i){const auto start=clock.nsecsElapsed();ob->setValue(int(qint64(ob->maximum())*(i*37%120)/119));old.resize(230+(i%20)*12,500);QApplication::processEvents();before.append((clock.nsecsElapsed()-start)/1000);}
        std::sort(before.begin(),before.end());fprintf(stderr,"Old per-node scene %lld items: build %lld us, resize+scroll p50=%lld us p95=%lld us max=%lld us\n",(long long)scene.items().size(),(long long)oldBuild,(long long)before[60],(long long)before[114],(long long)before.last());
        old.hide();HistoryGraph trial;trial.resize(420,500);clock.restart();e->showHistory(&trial,&trial);QApplication::processEvents();auto trialBuild=clock.nsecsElapsed()/1000;QList<qint64> after;
        auto *tb=trial.verticalScrollBar();for(int i=0;i<120;++i){const auto start=clock.nsecsElapsed();tb->setValue(int(qint64(tb->maximum())*(i*37%120)/119));trial.resize(230+(i%20)*12,500);QApplication::processEvents();after.append((clock.nsecsElapsed()-start)/1000);}
        std::sort(after.begin(),after.end());fprintf(stderr,"Virtual standalone: build %lld us, resize+scroll p50=%lld us p95=%lld us max=%lld us\n",(long long)trialBuild,(long long)after[60],(long long)after[114],(long long)after.last());
        dock->hide();return historyGraph->count()==0&&!historyRefresh->isActive();
    }
    bool searchPanelSmoke() {
        show();
        add({}, "cat dog cat", "Search test");
        findReplace(true);
        if (!searchPanel->isVisible() || !replaceRow->isVisible() || QApplication::activeModalWidget())
            return false;
        findField->setText("dog");
        countSearch();
        findField->setText("cat");
        replaceField->setText("fox");
        countSearch();
        QElapsedTimer wait;
        wait.start();
        while (searchMessage->text() != "2 matches" && wait.elapsed() < 2000) {
            QApplication::processEvents();
            QThread::msleep(1);
        }
        if (searchMessage->text() != "2 matches")
            return false;
        if (qEnvironmentVariableIsSet("MYTED_SEARCH_SCREENSHOT")) {
            QApplication::processEvents();
            grab().save(qEnvironmentVariable("MYTED_SEARCH_SCREENSHOT"));
        }
        for (auto *b : replaceRow->findChildren<QPushButton *>())
            if (b->text() == "Replace all")
                b->click();
        if (current().editor->toPlainText() != "fox dog fox")
            return false;
        findField->setText("fox");
        selectButton->click();
        if (searchPanel->isVisible() || current().editor->extra.size() != 1)
            return false;
        findReplace(false);
        if (replaceRow->isVisible())
            return false;
        closeSearch();
        return !searchPanel->isVisible();
    }
    bool pageHistorySmoke() {
        QTemporaryFile f;
        if (!f.open())
            return false;
        QByteArray chunk(1024 * 1024, 'a');
        for (int i = 0; i < 33; ++i)
            if (f.write(chunk) != chunk.size())
                return false;
        f.flush();
        openPath(f.fileName());
        auto &d = current();
        if (!enablePageEdit(d))
            return false;
        auto c = d.editor->textCursor();
        c.setPosition(0);
        c.setPosition(1, QTextCursor::KeepAnchor);
        c.insertText("X");
        if (!saveMapped(d) || !loadPage(d, pageBytes) || !loadPage(d, 0) || !enablePageEdit(d))
            return false;
        d.editor->undo();
        if (!d.editor->toPlainText().startsWith("aa"))
            return false;
        d.editor->redo();
        if (!d.editor->toPlainText().startsWith("Xa"))
            return false;
        if (!loadPage(d, pageBytes))
            return false;
        auto view = d.editor->view();
        auto state = object(workspace_snapshot(model.get(), stack->currentIndex(), &view));
        restoreMapped(state);
        auto &restored = current();
        if (!loadPage(restored, 0) || !enablePageEdit(restored))
            return false;
        restored.editor->undo();
        return restored.editor->toPlainText().startsWith("aa");
    }
    bool mappedLinewiseSmoke(){
        QTemporaryFile f;
        if(!f.open()||!f.resize(33LL*1024*1024))return false;
        const QByteArray beginning="before\r\nwhole logical line\r\n";
        const QByteArray rest=QByteArray("next\r\n").repeated(50000);
        if(!f.seek(0)||f.write(beginning)!=beginning.size()||f.write(rest)!=rest.size()||!f.flush())return false;
        if(!openLarge(f.fileName(),12))return false;
        auto &d=current();auto *e=d.editor;
        auto wait=[&]{
            QElapsedTimer timer;timer.start();
            while(timer.elapsed()<15000&&e->mappedLinewiseBusy()){
                QApplication::processEvents();QThread::msleep(2);
            }
            return !e->mappedLinewiseBusy();
        };
        auto caret=[&](int pos){auto c=e->textCursor();c.setPosition(pos);e->setTextCursor(c);};
        const auto original=e->toPlainText();
        // Cursor leaves and returns before any event loop dispatch: a
        // completed stale worker still cannot replace the newer clipboard.
        QApplication::clipboard()->setText("sentinel");caret(2);
        e->copySelection(false);caret(3);caret(2);
        if(!wait()||QApplication::clipboard()->text()!="sentinel"||e->toPlainText()!=original)return false;
        e->copySelection(false);
        if(!wait()||QApplication::clipboard()->text()!="whole logical line\n"||
            !QApplication::clipboard()->mimeData()->hasFormat(Editor::linewiseMime)||
            d.offset!=12||e->toPlainText()!=original||e->document()->isModified())return false;
        if(!enablePageEdit(d))return false;
        // Queue dependent paste without processing events. Movement cancels
        // it explicitly and must never paste the sentinel from the old MIME.
        QApplication::clipboard()->setText("sentinel");caret(2);
        QString refusal;const auto notice=e->mappedError;
        e->mappedError=[&](const QString &error){refusal=error;};
        e->copySelection(true);e->pasteAll();caret(3);caret(2);
        if(!wait()||refusal.isEmpty()||QApplication::clipboard()->text()!="sentinel"||
            e->toPlainText()!=original||e->document()->isModified())return false;
        e->mappedError=notice;
        e->copySelection(false);e->pasteAll();
        if(!wait()||d.offset!=6||!e->toPlainText().startsWith("\nwhole logical line\nwhole logical line\n")||
            QApplication::clipboard()->text()!="whole logical line\n"||!e->document()->isModified())return false;
        // Restore the initial visible frame for the independent cut/paste
        // sequence. Undo retains the expanded frame's ownership.
        e->undo();
        if(e->document()->isModified()||!e->toPlainText().startsWith("\nwhole logical line\n"))return false;
        caret(3);QApplication::clipboard()->setText("old unrelated clipboard");
        e->copySelection(true);e->pasteAll();
        if(!wait()||!e->toPlainText().startsWith("\nwhole logical line\nnext\n")||
            QApplication::clipboard()->text()!="whole logical line\n")return false;
        // X then V creates two ordinary revisions; Undo twice restores
        // the prior saved text, including its original backing span.
        e->undo();e->undo();
        if(e->document()->isModified()||!e->toPlainText().startsWith("\nwhole logical line\nnext\n"))return false;
        caret(3);
        e->copySelection(true);
        if(!wait()||d.offset!=6||!e->document()->isModified()||
            !e->toPlainText().startsWith("\nnext\n")||
            QApplication::clipboard()->text()!="whole logical line\n")return false;
        e->undo();
        if(!e->toPlainText().startsWith("\nwhole logical line\nnext\n")||e->document()->isModified())return false;
        e->redo();
        if(!e->toPlainText().startsWith("\nnext\n")||!saveMapped(d))return false;
        QFile check(d.path);
        if(!check.open(QIODevice::ReadOnly)||check.read(14)!="before\r\nnext\r\n")return false;
        check.close();
        if(!enablePageEdit(d))return false;
        caret(1);e->pasteAll();
        if(!wait()||!e->toPlainText().startsWith("\nwhole logical line\nnext\n")||!saveMapped(d))return false;
        if(!check.open(QIODevice::ReadOnly)||check.read(beginning.size())!=beginning)return false;
        // Without dispatching events, retire the active owner and replace
        // the one pending request twice. Only the final surviving owner
        // can publish. No per-document queued worker survives retirement.
        QTemporaryFile small;
        if(!small.open()||small.write("first\nsecond\nlast\n")!=18||!small.flush())return false;
        auto editorAt=[&](int pos){
            auto widget=std::make_unique<Editor>();
            const auto page=widget->page(small.fileName(),0);
            widget->setPlainText(page["text"].toString());
            auto c=widget->textCursor();c.setPosition(pos);widget->setTextCursor(c);
            return widget;
        };
        auto first=editorAt(1),second=editorAt(7),third=editorAt(7),last=editorAt(14);
        QApplication::clipboard()->setText("queue sentinel");
        first->copySelection(false);
        if(!Editor::mappedLinewiseWorkerBusy()||!first->mappedLinewiseBusy())return false;
        second->copySelection(false);second->pasteAll();
        QString retiredNotice;
        second->mappedError=[&](const QString &message){retiredNotice=message;};
        third->copySelection(false);
        if(second->mappedLinewiseBusy()||!third->mappedLinewiseBusy()||retiredNotice.isEmpty())return false;
        third->retire();
        if(third->mappedLinewiseBusy())return false;
        first->retire();first.reset();
        last->copySelection(false);
        if(!Editor::mappedLinewiseWorkerBusy()||!last->mappedLinewiseBusy())return false;
        QElapsedTimer drained;drained.start();
        while(drained.elapsed()<15000&&Editor::mappedLinewiseWorkerBusy()){
            QApplication::processEvents();QThread::msleep(2);
        }
        if(Editor::mappedLinewiseWorkerBusy()||last->mappedLinewiseBusy()||QApplication::clipboard()->text()!="last\n")return false;
        fprintf(stderr,"MAPPED_LINEWISE PASS stale owner, rapid C/X-V, bounded retired owners, true logical line copy/cut/paste, undo, redo, CRLF save\n");
        return true;
    }
    bool mappedEditSmoke() {
        QTemporaryFile f;
        if (!f.open())
            return false;
        QByteArray chunk(1024 * 1024, 'a');
        for (int i = 0; i < 33; ++i)
            if (f.write(chunk) != chunk.size())
                return false;
        f.flush();
        openPath(f.fileName());
        auto &d = current();
        if (!enablePageEdit(d))
            return false;
        d.editor->moveCursor(QTextCursor::Start);
        d.editor->insertPlainText("XYZ");
        if (loadPage(d, pageBytes))
            return false;
        if (!saveMapped(d))
            return false;
        QFile check(d.path);
        if (!check.open(QIODevice::ReadOnly))
            return false;
        return check.size() == 33LL * 1024 * 1024 + 3 && check.read(5) == "XYZaa" &&
               check.seek(check.size() - 3) && check.readAll() == "aaa";
    }
    bool largeSmoke() {
        QTemporaryFile f;
        if (!f.open() || !f.resize(qint64(3) * 1024 * 1024 * 1024))
            return false;
        f.seek(0);
        f.write(QByteArray::fromHex("78e282") + "needle\nneedle");
        f.seek(8 * 1024 * 1024 - 3);
        f.write("boundary fixture");
        f.seek(qint64(2) * 1024 * 1024 * 1024);
        f.write("large fixture");
        f.flush();
        openPath(f.fileName());
        auto &d = current();
        if (!d.largeSize || !d.editor->isReadOnly())
            return false;
        // The malformed two-byte sequence displays as one UTF-16 unit.
        // Searching from the following cursor must not skip the first hit.
        auto cursor = d.editor->textCursor();
        cursor.setPosition(2);
        d.editor->setTextCursor(cursor);
        if (d.editor->origin(2) != 3 || !findLarge("needle", true) || d.offset != 3 ||
            d.editor->textCursor().selectedText() != "needle")
            return false;
        if (!findLarge("needle", true) || d.offset != 10 || !loadPage(d, 0))
            return false;
        if (!findLarge("boundary fixture", true) || d.offset != 8 * 1024 * 1024 - 3)
            return false;
        if (!loadPage(d, qint64(2) * 1024 * 1024 * 1024) ||
            !d.editor->toPlainText().startsWith("large fixture") ||
            d.editor->toPlainText().size() > pageBytes)
            return false;
        return findLarge("boundary fixture", true, true) && current().offset == 8 * 1024 * 1024 - 3;
    }
    bool mappedSearchOwnershipSmoke() {
        // The real search progress callback runs a Qt event loop. Replace
        // only an owned sparse fixture, or change its cursor/query while
        // that callback runs. The retired offset must never be applied.
        if(QFileInfo::exists("/home/a"))return false;
        QTemporaryDir dir;
        if(!dir.isValid())return false;
        const auto path=dir.filePath("search");
        const auto replacement=dir.filePath("replacement");
        constexpr qint64 hit=8LL*1024*1024+128;
        auto create=[&](const QString &name,const QByteArray &text){
            QFile file(name);
            return file.open(QIODevice::ReadWrite)&&file.resize(33LL*1024*1024)&&
                   file.seek(hit)&&file.write(text)==text.size()&&file.flush();
        };
        if(!create(path,"needle")||!create(replacement,"WRONG!"))return false;
        openPath(path);
        QApplication::processEvents();
        auto *editor=current().editor;
        if(!current().largeSize||current().offset!=0)return false;
        const auto before=editor->toPlainText();
        QTimer change;
        change.setSingleShot(true);
        bool replaced=false;
        connect(&change,&QTimer::timeout,this,[&]{
            replaced=std::rename(QFile::encodeName(replacement).constData(),
                                 QFile::encodeName(path).constData())==0;
        });
        change.start(0);
        const bool stale=findLarge("needle",true);
        change.stop();
        if(stale||!replaced||current().editor!=editor||current().offset!=0||
           editor->toPlainText()!=before)return false;
        // An intentional fresh reload/search still finds the replacement.
        if(!loadPage(current(),0)||!findLarge("WRONG!",true)||current().offset!=hit||
           editor->textCursor().selectedText()!="WRONG!")return false;
        if(!loadPage(current(),0))return false;
        QApplication::processEvents();
        QTimer cursorMove;
        cursorMove.setSingleShot(true);
        bool moved=false;
        connect(&cursorMove,&QTimer::timeout,this,[&]{
            auto c=editor->textCursor();c.setPosition(1);editor->setTextCursor(c);moved=true;
        });
        cursorMove.start(0);
        const bool staleCursor=findLarge("WRONG!",true);
        cursorMove.stop();
        if(staleCursor||!moved||current().offset!=0||editor->textCursor().position()!=1)return false;
        QTimer queryEdit;
        queryEdit.setSingleShot(true);
        findField->setText("WRONG!");
        QApplication::processEvents();
        bool changed=false;
        connect(&queryEdit,&QTimer::timeout,this,[&]{
            findField->setText("different");changed=true;
        });
        queryEdit.start(0);
        const bool staleQuery=findLarge("WRONG!",true);
        queryEdit.stop();
        return !staleQuery&&changed&&current().offset==0&&findField->text()=="different";
    }
    bool archiveSmoke() {
        add({}, "scratch contents", "Scratch", true);
        if (!renameScratch(stack->currentIndex(), "Named notes"))
            return false;
        const auto before = archived().size();
        auto *draft = current().editor;
        closeDoc(QMessageBox::Cancel);
        if (current().editor != draft || draft->toPlainText() != "scratch contents" ||
            archived().size() != before)
            return false;
        closeDoc(Keep);
        if (archived().size() != before + 1)
            return false;
        reopenArchived(archived().size() - 1);
        if (current().editor->toPlainText() != "scratch contents" || current().name != "Named notes")
            return false;
        add();
        auto *untitled = current().editor;
        untitled->insertPlainText("unsaved");
        closeDoc(QMessageBox::Cancel);
        if (current().editor != untitled || untitled->toPlainText() != "unsaved")
            return false;
        closeDoc(QMessageBox::Discard);
        if (current().name != "Named notes")
            return false;
        if (archived().size() != before)
            return false;
        QTemporaryFile f;
        if (!f.open())
            return false;
        f.write("disk");
        f.flush();
        openPath(f.fileName());
        current().editor->insertPlainText("draft");
        closeDoc(Keep);
        openPath(f.fileName());
        if (current().editor->toPlainText() != "draftdisk")
            return false;
        f.seek(0);
        return f.readAll() == "disk";
    }
    bool fileSmoke() {
        QTemporaryDir dir;
        if (!dir.isValid())
            return false;
        auto path = dir.filePath("文書.txt");
        QFile file(path);
        if (!file.open(QIODevice::WriteOnly) || file.write("first\r\nlast") != 11)
            return false;
        file.close();
        openPath(path);
        auto *e = current().editor;
        if (e->toPlainText() != "first\nlast")
            return false;
        e->moveCursor(QTextCursor::End);
        e->insertAll(QStringLiteral(" 🦀"));
        if (!save() || e->document()->isModified())
            return false;
        if (!file.open(QIODevice::ReadOnly) ||
            file.readAll() != QStringLiteral("first\r\nlast 🦀").toUtf8())
            return false;
        file.close();
        e->undo();
        if (!e->document()->isModified() || e->toPlainText() != "first\nlast")
            return false;
        e->redo();
        if (e->document()->isModified())
            return false;
        // Exercise the real GUI Save path after redo returns to the saved
        // revision. It must not replace either the file or recovery checkpoint.
        const auto recovery = QDir(qEnvironmentVariable("XDG_STATE_HOME")).filePath("myted/session.json");
        auto statPath = [](const QString &p, struct stat &result) {
            return ::stat(QFile::encodeName(p).constData(), &result) == 0;
        };
        auto sameVersion = [](const struct stat &a, const struct stat &b) {
            return a.st_dev == b.st_dev && a.st_ino == b.st_ino && a.st_size == b.st_size &&
                   a.st_mtim.tv_sec == b.st_mtim.tv_sec && a.st_mtim.tv_nsec == b.st_mtim.tv_nsec;
        };
        struct stat before{}, after{}, recoveryBefore{}, recoveryAfter{};
        if (!statPath(path, before) || !statPath(recovery, recoveryBefore) || !save() ||
            e->document()->isModified() || !statPath(path, after) || !statPath(recovery, recoveryAfter) ||
            !sameVersion(before, after) || !sameVersion(recoveryBefore, recoveryAfter))
            return false;
        e->insertAll(" draft");
        closeDoc(QMessageBox::Cancel);
        if (current().editor != e)
            return false;
        closeDoc(Keep);
        openPath(path);
        if (!current().editor->toPlainText().endsWith(" draft"))
            return false;
        closeDoc(QMessageBox::Discard);
        openPath(path);
        return current().editor->toPlainText() == QStringLiteral("first\nlast 🦀");
    }
    bool activateForInput() {
        show();
        QApplication::processEvents();
        windowHandle()->requestActivate();
        QDeadlineTimer timeout(1000);
        while (!isActiveWindow() && !timeout.hasExpired()) {
            QApplication::processEvents(QEventLoop::AllEvents, 10);
            if (!isActiveWindow())
                QThread::msleep(1);
        }
        return isActiveWindow();
    }
    bool interactionSmoke() {
        if (!activateForInput())
            return false;
        add({}, "abc\nabc\nabc", "Cursor test", false);
        auto *ed = current().editor;
        ed->moveCursor(QTextCursor::Start);
        QKeyEvent down(QEvent::KeyPress, Qt::Key_Down, Qt::ControlModifier | Qt::AltModifier);
        QApplication::sendEvent(ed, &down);
        if (ed->extra.size() != 1)
            return false;
        QKeyEvent key(QEvent::KeyPress, Qt::Key_X, Qt::NoModifier, "x");
        QApplication::sendEvent(ed, &key);
        if (ed->toPlainText() != "xabc\nxabc\nabc")
            return false;
        add({}, "draft", "Test draft", true);
        if (confirmClose(false, QMessageBox::Cancel) != QMessageBox::Cancel)
            return false;
        if (confirmClose(false, QMessageBox::Discard) != QMessageBox::Discard)
            return false;
        add();
        int before = tabs->count();
        auto point = tabs->tabRect(tabs->currentIndex()).center();
        QMouseEvent middle(QEvent::MouseButtonPress, point, tabs->mapToGlobal(point), Qt::MiddleButton,
                           Qt::MiddleButton, Qt::NoModifier);
        QApplication::sendEvent(tabs, &middle);
        if (tabs->count() != before - 1)
            return false;
        QTemporaryFile file;
        if (!file.open())
            return false;
        file.write("drop fixture");
        file.flush();
        QMimeData mime;
        mime.setUrls({QUrl::fromLocalFile(file.fileName())});
        auto *viewport = current().editor->viewport();
        QDragEnterEvent enter(QPoint(5, 5), Qt::CopyAction, &mime, Qt::LeftButton, Qt::NoModifier);
        QApplication::sendEvent(viewport, &enter);
        QDropEvent drop(QPointF(5, 5), Qt::CopyAction, &mime, Qt::LeftButton, Qt::NoModifier);
        QApplication::sendEvent(viewport, &drop);
        return drop.isAccepted() && current().editor->toPlainText() == "drop fixture";
    }
    bool layoutSmoke() {
        if (!activateForInput())
            return false;
        if (menuBar()->isVisible() || !tabs->isVisible())
            return false;
        auto *editor = current().editor;
        QKeyEvent press(QEvent::KeyPress, Qt::Key_Alt, Qt::AltModifier);
        QKeyEvent release(QEvent::KeyRelease, Qt::Key_Alt, Qt::NoModifier);
        QApplication::sendEvent(editor, &press);
        QApplication::sendEvent(editor, &release);
        if (!menuBar()->isVisible() || !tabs->isVisible())
            return false;
        QApplication::sendEvent(editor, &press);
        QApplication::sendEvent(editor, &release);
        if (menuBar()->isVisible() || !tabs->isVisible())
            return false;
        int before = tabs->count();
        QKeyEvent newKey(QEvent::KeyPress, Qt::Key_N, Qt::ControlModifier);
        QApplication::sendEvent(current().editor, &newKey);
        QApplication::processEvents();
        if (tabs->count() != before + 1)
            return false;
        if (findChild<QStatusBar *>())
            return false;
        auto *draft = current().editor;
        draft->insertPlainText("hello world");
        const auto area = draft->viewport()->geometry();
        QKeyEvent info(QEvent::KeyPress, Qt::Key_I, Qt::ControlModifier);
        QApplication::sendEvent(draft, &info);
        QApplication::processEvents();
        auto *popup = findChild<QMenu *>("documentInfo");
        if (!popup || !popup->isVisible() || area != draft->viewport()->geometry())
            return false;
        QStringList values;
        for (auto *label : popup->findChildren<QLabel *>())
            values.append(label->text());
        if (!values.contains("Ln 1, Col 12") || !values.contains("2") || !values.contains("UTF-8"))
            return false;
        if (qEnvironmentVariableIsSet("MYTED_INFO_SCREENSHOT"))
            popup->grab().save(qEnvironmentVariable("MYTED_INFO_SCREENSHOT"));
        popup->close();
        QApplication::processEvents();
        tabs->setCurrentIndex(0);
        if (stack->currentIndex() != 0)
            return false;
        auto *first = current().editor;
        tabs->moveTab(0, tabs->count() - 1);
        if (docs.last().editor != first || stack->widget(stack->count() - 1) != first->scrollHost)
            return false;
        numbersAction->setChecked(false);
        if (current().editor->visibleGutterWidth() != 0)
            return false;
        numbersAction->setChecked(true);
        if (current().editor->visibleGutterWidth() == 0)
            return false;
        titleAction->setChecked(true);
        if (windowFlags() & Qt::FramelessWindowHint)
            return false;
        titleAction->setChecked(false);
        return bool(windowFlags() & Qt::FramelessWindowHint);
    }
};
static int benchmark() {
    Editor e;
    QString text;
    for (int i = 0; i < 100000; ++i)
        text += "A line of plain text with a matching word.\n";
    QElapsedTimer timer;
    timer.start();
    e.setPlainText(text);
    fprintf(stderr, "load ms %lld bytes %lld\n", (long long)timer.elapsed(),
            (long long)text.toUtf8().size());
    timer.restart();
    for (int i = 0; i < 100; ++i) {
        e.moveCursor(QTextCursor::End);
        e.insertPlainText("x");
    }
    fprintf(stderr, "100 single edits ms %lld\n", (long long)timer.elapsed());
    e.setPlainText(text);
    timer.restart();
    auto matches = e.matches(Search("matching"));
    fprintf(stderr, "search ms %lld matches %lld\n", (long long)timer.elapsed(), (long long)matches.size());
    if (matches.size() != 100000)
        return 31;
    timer.restart();
    e.selectMatches(matches.mid(0, 1000));
    matches.clear();
    QKeyEvent key(QEvent::KeyPress, Qt::Key_X, Qt::NoModifier, "x");
    QApplication::sendEvent(&e, &key);
    fprintf(stderr, "1000 edits ms %lld\n", (long long)timer.elapsed());
    if (e.toPlainText().count("matching") != 99000)
        return 32;
    timer.restart();
    e.deleteAll(true, false);
    fprintf(stderr, "1000 deletions ms %lld\n", (long long)timer.elapsed());
    timer.restart();
    int n = e.replaceAll(Search("(matching)"), "$1!", true);
    fprintf(stderr, "99000 regex replacements ms %lld\n", (long long)timer.elapsed());
    return n == 99000 ? 0 : 34;
}
// Exact production Rust FFI and real widget routes for the grouped
// scalar-safe clipboard and borrowed history-record changes. These are
// embedded in the one packaged executable, not a separate Cargo harness.
static int packagedScalarClipboardSmoke() {
    const QString sample=QStringLiteral("a😀bXY");
    std::unique_ptr<void,decltype(&history_free)> model(history_new(),history_free);
    const int initial[2]={0,0};
    constexpr auto stamp="2026-12-26T00:00:00Z";
    if(!model||!history_record(model.get(),sample.utf16(),size_t(sample.size()),-1,0,
       size_t(sample.size()),stamp,initial,1))return 245;
    auto check=[&](std::initializer_list<int> input,const QString &text,const QJsonArray &ranges){
        if(input.size()%2!=0)return false;
        auto *raw=editor_command(model.get(),input.begin(),input.size()/2,"clipboard");
        if(!raw)return false;
        return object(raw)==QJsonObject{{"text",text},{"ranges",ranges},{"linewise",false}};
    };
    // Explicit raw UTF-16 offsets: do not rely on Qt's cursor to retain a
    // deliberately split surrogate input. Exact same four Rust test cases.
    if(!check({1,2,3,2},QStringLiteral("😀"),QJsonArray{QJsonArray{1,3}})||
       !check({0,2,4,2},QStringLiteral("a😀b"),QJsonArray{QJsonArray{0,4}})||
       !check({5,6,3,2,1,2,4,4,0,1},QStringLiteral("a\n😀\nY"),
              QJsonArray{QJsonArray{5,6},QJsonArray{1,3},QJsonArray{0,1}})||
       !check({4,2,1,3,0,2,3,5},QStringLiteral("a😀bX"),QJsonArray{QJsonArray{0,5}}))return 246;
    // Also exercise the actual widget with overlapping representable
    // scalar selections. Return QMimeData directly, never system clipboard.
    Editor e;
    e.setPlainText(sample);e.selectMatches({{1,3},{1,4}});
    auto cut=e.clipboardData(true);
    if(!cut||cut->text()!=QStringLiteral("😀b")||cut->hasFormat(Editor::linewiseMime)||
       e.toPlainText()!=QStringLiteral("aXY")||e.textCursor().position()!=1||!e.extra.isEmpty())return 247;
    e.undo();
    if(e.toPlainText()!=sample||e.textCursor().anchor()!=1||e.textCursor().position()!=3||
       e.extra.size()!=1||e.extra.first().anchor!=1||e.extra.first().pos!=4)return 248;
    e.redo();
    if(e.toPlainText()!=QStringLiteral("aXY")||e.textCursor().position()!=1||
       e.textCursor().hasSelection()||!e.extra.isEmpty())return 249;
    e.setPlainText("one\ntwo\nthree");e.selectMatches({{5,5},{13,13}});
    auto suffix=e.clipboardData(true);
    if(!suffix||suffix->text()!="two\nthree\n"||suffix->data(Editor::linewiseMime)!="1"||
       e.toPlainText()!="one"||e.textCursor().position()!=3||!e.extra.isEmpty())return 250;
    e.undo();
    if(e.toPlainText()!="one\ntwo\nthree"||e.textCursor().position()!=5||
       e.textCursor().hasSelection()||e.extra.size()!=1||e.extra.first().anchor!=13||e.extra.first().pos!=13)return 251;
    fprintf(stderr,"PACKAGED_SCALAR_CLIPBOARD PASS 4 raw UTF16 groups, widget overlap cut/undo/redo and EOF suffix\n");
    return 0;
}
static int packagedBorrowedHistorySmoke() {
    const QString before=QStringLiteral("a😀z"), after=QStringLiteral("a日🌱z");
    constexpr auto stamp="2026-12-26T00:00:00Z";
    // history_record consumes a raw Rust slice: use a non-null aligned
    // pair even when n=0, matching the empty cursor list in the Rust test.
    const int noCursors[2]={0,0};
    std::unique_ptr<void,decltype(&history_free)> full(history_new(),history_free),incremental(history_new(),history_free);
    auto text=[&](const void *h){
        size_t len=0;const auto *data=history_text(h,&len);
        return textFromNativeUtf16(data,len);
    };
    auto exported=[](void *h){return object(history_export(h,nullptr,0));};
    for(auto *h:{full.get(),incremental.get()}){
        if(!h||!history_record(h,before.utf16(),size_t(before.size()),-1,0,
            size_t(before.size()),stamp,noCursors,0)||text(h)!=before)return 252;
        const auto root=exported(h);
        const QString invalid=QStringLiteral("X");
        // offset2 is the low surrogate of 😀: even a zero-removal splice
        // there must fail before changing retained text or revision bytes.
        if(root.isEmpty()||history_record(h,invalid.utf16(),1,2,0,size_t(before.size()+1),stamp,noCursors,0)||
           text(h)!=before||exported(h)!=root)return 253;
    }
    {
        QString input=after;input.detach();
        if(!history_record(incremental.get(),input.utf16()+1,3,1,2,size_t(input.size()),stamp,noCursors,0)||
           !history_record(full.get(),input.utf16(),size_t(input.size()),-1,0,size_t(input.size()),stamp,noCursors,0))return 254;
        // Reuse the caller buffer before export; neither retained revision
        // nor canonical history may borrow it beyond history_record.
        input.fill(QChar('X'));
    }
    const auto fullExport=exported(full.get());
    if(fullExport.isEmpty()||fullExport!=exported(incremental.get())||
       fullExport["nodes"].toArray().size()!=2||fullExport["current"].toInt()!=1||
       text(full.get())!=after||text(incremental.get())!=after)return 254;
    for(auto *h:{full.get(),incremental.get()}){
        for(int revision:{0,1}){
            HistoryJump result{};
            if(!history_jump(h,revision,noCursors,0,nullptr,0,&result)||!result.state)return 255;
            const auto state=object(result.state);
            if(state.isEmpty()||text(h)!=(revision==0?before:after))return 255;
        }
    }
    fprintf(stderr,"PACKAGED_BORROWED_HISTORY PASS full/incremental owned parity, split scalar refusal and root/revision reconstruction\n");
    return 0;
}
static int linewiseClipboardSmoke() {
    // Linewise clipboard semantics through actual editor/production Rust,
    // without using the system clipboard. Retain plain text for other apps.
    {
        Editor line;
        line.setPlainText("one\ntwo\nthree");
        line.selectMatches({{5,5}});
        auto cut=line.clipboardData(true);
        if(!cut || cut->text()!="two\n" || cut->data(Editor::linewiseMime)!="1" ||
           line.toPlainText()!="one\nthree")return 181;
        line.undo();
        if(line.toPlainText()!="one\ntwo\nthree" || line.textCursor().position()!=5 ||
           line.textCursor().hasSelection())return 182;
        line.selectMatches({{13,13}});
        auto final=line.clipboardData(true);
        if(!final || final->text()!="three\n" || line.toPlainText()!="one\ntwo")return 183;
        line.undo();
        if(line.toPlainText()!="one\ntwo\nthree" || line.textCursor().position()!=13 ||
           line.textCursor().hasSelection())return 184;
        line.setPlainText("abc\ndef");
        line.selectMatches({{1,1}});
        line.pasteMime(cut.get());
        if(line.toPlainText()!="two\nabc\ndef" || line.textCursor().position()!=4)return 185;
        line.undo();
        if(line.toPlainText()!="abc\ndef" || line.textCursor().position()!=1 ||
           line.textCursor().hasSelection())return 186;
        line.selectMatches({{1,1},{5,5}});
        QMimeData pair;pair.setText("α\nβ\n");pair.setData(Editor::linewiseMime,"1");
        line.pasteMime(&pair);
        if(line.toPlainText()!=QStringLiteral("α\nabc\nβ\ndef") || line.extra.size()!=1)return 187;
        line.undo();
        if(line.toPlainText()!="abc\ndef" || line.textCursor().position()!=1 ||
           line.extra.size()!=1 || line.extra.first().pos!=5)return 188;
        line.selectMatches({{1,1},{2,2}});
        line.pasteMime(&pair);
        if(line.toPlainText()!=QStringLiteral("α\nβ\nabc\ndef") || !line.extra.isEmpty())return 189;
        line.setPlainText("abc\ndef");
        line.selectMatches({{2,2},{1,1},{5,5}});
        line.pasteMime(&pair);
        if(line.toPlainText()!=QStringLiteral("α\nabc\nβ\ndef") ||
           line.textCursor().position()!=2 || line.extra.size()!=1)return 195;
        line.undo();
        if(line.toPlainText()!="abc\ndef" || line.textCursor().position()!=2 ||
           line.extra.size()!=2 || line.extra.first().pos!=1 || line.extra.last().pos!=5)return 196;
        line.setPlainText("abc");
        line.selectMatches({{1,1}});
        QMimeData plain;plain.setText("X\n");
        line.pasteMime(&plain);
        if(line.toPlainText()!="aX\nbc")return 190;
        line.setPlainText("abc");
        line.selectMatches({{1,2}});
        auto selected=line.clipboardData(false);
        if(!selected || selected->text()!="b" || selected->hasFormat(Editor::linewiseMime))return 191;
        line.pasteMime(cut.get());
        if(line.toPlainText()!="atwo\nc")return 192;
        line.setPlainText("abc");
        line.selectMatches({{3,3}});
        line.pasteMime(final.get());
        if(line.toPlainText()!="three\nabc" || line.textCursor().position()!=6)return 193;
        line.setPlainText("abc\ndef");
        line.selectMatches({{1,2},{5,5}});
        line.pasteMime(&pair);
        if(line.toPlainText()!=QStringLiteral("aαc\ndβef"))return 194;
        fprintf(stderr,"LINEWISE_CLIPBOARD PASS cut/last/undo/interior/multi/dedupe/generic/selected/mixed\n");
    }
    return 0;
}
// Actual native Editor events, not direct cursor range injection.
static void wordDrag_event(QPlainTextEdit &e, QPoint to, QEvent::Type type, Qt::MouseButton button, Qt::MouseButtons buttons){
 auto *w=e.viewport();
 QMouseEvent ev(type,QPointF(to),QPointF(w->mapToGlobal(to)),button,buttons,Qt::NoModifier);
 QApplication::sendEvent(w,&ev);
}
static void wordDrag_move(QPlainTextEdit &e,QPoint p){wordDrag_event(e,p,QEvent::MouseMove,Qt::NoButton,Qt::LeftButton);QApplication::processEvents();}
static void wordDrag_dbl(QPlainTextEdit &e,QPoint p){wordDrag_event(e,p,QEvent::MouseButtonPress,Qt::LeftButton,Qt::LeftButton);wordDrag_event(e,p,QEvent::MouseButtonRelease,Qt::LeftButton,Qt::NoButton);wordDrag_event(e,p,QEvent::MouseButtonDblClick,Qt::LeftButton,Qt::LeftButton);}
static void wordDrag_release(QPlainTextEdit &e,QPoint p){wordDrag_event(e,p,QEvent::MouseButtonRelease,Qt::LeftButton,Qt::NoButton);QApplication::processEvents();}
static QPoint wordDrag_at(QPlainTextEdit &e,int pos){QTextCursor c(e.document());c.setPosition(pos);return e.cursorRect(c).center();}
static void wordDrag_reset(QPlainTextEdit &e,const QString &s){e.setPlainText(s);e.moveCursor(QTextCursor::Start);e.show();QApplication::processEvents();}
static bool wordDrag_expect(QPlainTextEdit &e,int a,int p,const char *name){
 const auto c=e.textCursor();bool ok=c.anchor()==a&&c.position()==p;
 fprintf(stderr,"%s %s %d:%d expected %d:%d\n",name,ok?"PASS":"FAIL",c.anchor(),c.position(),a,p);return ok;
}
static int wordDragBoundarySmoke(){
 Editor e;e.highlight->overrideLanguage="Plain Text";e.setLineWrapMode(QPlainTextEdit::NoWrap);e.setFont(QFont("Monospace",14));e.resize(600,200);bool ok=true;
 const QString s="hello (foo)";wordDrag_reset(e,s);wordDrag_dbl(e,wordDrag_at(e,2));ok&=wordDrag_expect(e,0,5,"native double");
 auto right=wordDrag_at(e,s.size());right.setX(e.viewport()->width()-10);wordDrag_move(e,right);ok&=wordDrag_expect(e,0,s.size(),"direct EOL");
 // Reverse into a word; native word selection must still own interior.
 wordDrag_move(e,wordDrag_at(e,9));ok&=wordDrag_expect(e,0,10,"reverse to interior word");wordDrag_move(e,wordDrag_at(e,8));ok&=wordDrag_expect(e,0,7,"native near-word boundary");
 wordDrag_move(e,wordDrag_at(e,2));ok&=wordDrag_expect(e,0,5,"reverse to origin");
 wordDrag_move(e,right);wordDrag_release(e,right);ok&=wordDrag_expect(e,0,s.size(),"EOL release");
 wordDrag_reset(e,"hello (foo)");wordDrag_dbl(e,wordDrag_at(e,2));for(int i=3;i<=e.toPlainText().size();++i)wordDrag_move(e,wordDrag_at(e,i));right=wordDrag_at(e,e.toPlainText().size());right.setX(e.viewport()->width()-10);wordDrag_move(e,right);wordDrag_release(e,right);ok&=wordDrag_expect(e,0,e.toPlainText().size(),"incremental final punctuation");
 wordDrag_reset(e,"(hello foo");wordDrag_dbl(e,wordDrag_at(e,8));auto left=wordDrag_at(e,0);left.setX(0);wordDrag_move(e,left);wordDrag_release(e,left);ok&=wordDrag_expect(e,10,0,"reverse initial punctuation");
 wordDrag_reset(e,QStringLiteral("hi foo😀)"));wordDrag_dbl(e,wordDrag_at(e,1));right=wordDrag_at(e,e.toPlainText().size());right.setX(e.viewport()->width()-10);wordDrag_move(e,right);wordDrag_release(e,right);ok&=wordDrag_expect(e,0,e.toPlainText().size(),"UTF16 supplementary plus punctuation");
 wordDrag_reset(e,QStringLiteral("hi a\u0301)"));wordDrag_dbl(e,wordDrag_at(e,1));right=wordDrag_at(e,e.toPlainText().size());right.setX(e.viewport()->width()-10);wordDrag_move(e,right);wordDrag_release(e,right);ok&=wordDrag_expect(e,0,e.toPlainText().size(),"combining + punctuation");
 wordDrag_reset(e,"hi foo)\n\n");wordDrag_dbl(e,wordDrag_at(e,1));right=wordDrag_at(e,8);right.setX(e.viewport()->width()-10);wordDrag_move(e,right);wordDrag_release(e,right);ok&=wordDrag_expect(e,0,8,"empty logical line");
 wordDrag_reset(e,"hi abc)\nnext]");wordDrag_dbl(e,wordDrag_at(e,1));right=wordDrag_at(e,e.toPlainText().size());right.setX(e.viewport()->width()-10);wordDrag_move(e,right);wordDrag_release(e,right);ok&=wordDrag_expect(e,0,e.toPlainText().size(),"other logical line");
 wordDrag_reset(e,"hello foo ");wordDrag_dbl(e,wordDrag_at(e,2));right=wordDrag_at(e,e.toPlainText().size());right.setX(e.viewport()->width()-10);wordDrag_move(e,right);wordDrag_release(e,right);ok&=wordDrag_expect(e,0,e.toPlainText().size(),"trailing whitespace");
 wordDrag_reset(e,"hello (foo)");wordDrag_dbl(e,wordDrag_at(e,2));wordDrag_release(e,wordDrag_at(e,2));ok&=wordDrag_expect(e,0,5,"double-click only");
 wordDrag_event(e,wordDrag_at(e,8),QEvent::MouseButtonPress,Qt::LeftButton,Qt::LeftButton);wordDrag_move(e,wordDrag_at(e,9));wordDrag_release(e,wordDrag_at(e,9));ok&=wordDrag_expect(e,8,9,"ordinary char drag");
 wordDrag_reset(e,QStringLiteral("אבג דהו)"));wordDrag_dbl(e,wordDrag_at(e,1));auto bidiEnd=wordDrag_at(e,e.toPlainText().size());
 // The Qt caret's logical end may be visually left; use its actual hit.
 if(e.cursorForPosition(bidiEnd).position()!=e.toPlainText().size())bidiEnd.setX(bidiEnd.x()-1);
 if(e.cursorForPosition(bidiEnd).position()==e.toPlainText().size()){
     wordDrag_move(e,bidiEnd);wordDrag_release(e,bidiEnd);ok&=wordDrag_expect(e,0,e.toPlainText().size(),"bidi logical end");
 }else{fprintf(stderr,"bidi endpoint geometry FAIL\n");ok=false;}
 wordDrag_reset(e,"hello (foo)");wordDrag_dbl(e,wordDrag_at(e,2));wordDrag_move(e,wordDrag_at(e,9));
 QEvent ungrab(QEvent::UngrabMouse);QApplication::sendEvent(e.viewport(),&ungrab);
 right=wordDrag_at(e,e.toPlainText().size());right.setX(e.viewport()->width()-10);wordDrag_move(e,right);wordDrag_release(e,right);
 ok&=(e.textCursor().selectionEnd()!=e.toPlainText().size());fprintf(stderr,"ungrab %s\n",e.textCursor().selectionEnd()!=e.toPlainText().size()?"PASS":"FAIL");
 // Independent document and geometry: the earlier bidi fixture can
 // legitimately leave the native horizontal scrollbar at the other edge.
 Editor scroll;scroll.highlight->overrideLanguage="Plain Text";scroll.setLineWrapMode(QPlainTextEdit::NoWrap);scroll.setFont(QFont("Monospace",14));scroll.resize(180,240);
 wordDrag_reset(scroll,QString("hello ")+QString("word ").repeated(40)+")");wordDrag_dbl(scroll,wordDrag_at(scroll,2));ok&=wordDrag_expect(scroll,0,5,"stationary initial word");
 right=QPoint(scroll.viewport()->width()+3,wordDrag_at(scroll,2).y());wordDrag_move(scroll,right);
 scroll.horizontalScrollBar()->setValue(scroll.horizontalScrollBar()->maximum());QApplication::processEvents();
 ok&=wordDrag_expect(scroll,0,scroll.toPlainText().size(),"stationary pointer scrolling to EOL");
 wordDrag_release(scroll,right);
 e.setLineWrapMode(QPlainTextEdit::WidgetWidth);e.resize(180,240);wordDrag_reset(e,"hello foo bar baz lorem ipsum dolor sit amet)");wordDrag_dbl(e,wordDrag_at(e,2));right=wordDrag_at(e,e.toPlainText().size());right.setX(e.viewport()->width()-10);wordDrag_move(e,right);wordDrag_release(e,right);ok&=wordDrag_expect(e,0,e.toPlainText().size(),"wrapped final row");
 Editor shrink;shrink.highlight->overrideLanguage="Plain Text";shrink.setLineWrapMode(QPlainTextEdit::NoWrap);shrink.setFont(QFont("Monospace",14));shrink.resize(600,200);
 wordDrag_reset(shrink,"hello (foo)\nsecond)");wordDrag_dbl(shrink,wordDrag_at(shrink,2));right=wordDrag_at(shrink,shrink.toPlainText().size());right.setX(shrink.viewport()->width()-10);wordDrag_move(shrink,right);
 ok&=wordDrag_expect(shrink,0,shrink.toPlainText().size(),"extend across next line");
 auto firstEnd=wordDrag_at(shrink,11);firstEnd.setX(shrink.viewport()->width()-10);wordDrag_move(shrink,firstEnd);ok&=wordDrag_expect(shrink,0,11,"return to earlier blank line boundary");
 auto startEdge=wordDrag_at(shrink,0);startEdge.setX(0);wordDrag_move(shrink,startEdge);ok&=wordDrag_expect(shrink,0,5,"return to original block start");
 wordDrag_release(shrink,startEdge);
 if(ok)fprintf(stderr,"WORD_DRAG_BOUNDARY PASS native word drag, logical edges, cancellation, scroll and wrap\n");
 return ok?0:171;
}

static int duplicateCursorSmoke(){
    Editor e;e.resize(600,240);e.highlight->overrideLanguage="Plain Text";
    e.show();QApplication::processEvents();
    auto reset=[&](const QString &text,QList<Selection> ranges){
        e.setPlainText(text);e.selectMatches(std::move(ranges));
    };
    auto duplicate=[&]{
        QKeyEvent key(QEvent::KeyPress,Qt::Key_D,Qt::ControlModifier|Qt::ShiftModifier);
        QApplication::sendEvent(&e,&key);
    };
    bool ok=true;
    auto check=[&](const QString &text,const QList<Selection> &ranges,const char *why){
        const auto c=e.textCursor();
        bool valid=e.toPlainText()==text&&!ranges.isEmpty()&&
                   c.anchor()==ranges[0].anchor&&c.position()==ranges[0].pos&&
                   e.extra.size()+1==ranges.size();
        for(qsizetype i=1;valid&&i<ranges.size();++i)
            valid=e.extra[i-1].anchor==ranges[i].anchor&&e.extra[i-1].pos==ranges[i].pos;
        if(!valid){
            fprintf(stderr,"DUPLICATE_CURSOR FAIL %s actual=%s primary=%d:%d extras=%lld",
                    why,e.toPlainText().toUtf8().constData(),c.anchor(),c.position(),(long long)e.extra.size());
            for(const auto &r:e.extra)fprintf(stderr," %d:%d",r.anchor,r.pos);
            fprintf(stderr,"\n");ok=false;
        }
    };
    reset("ab",{{0,2}});duplicate();
    check("abab",{{0,4}},"single insertion affinity");
    reset("ab cd",{{0,2},{5,3}});
    const auto before=e.historyJson()["nodes"].toArray().size();
    duplicate();
    check("abab cdcd",{{0,4},{9,5}},"disjoint reversed selection ranges");
    if(e.historyJson()["nodes"].toArray().size()!=before+1){
        fprintf(stderr,"DUPLICATE_CURSOR FAIL disjoint insertions are not one undo revision\n");ok=false;
    }
    e.undo();check("ab cd",{{0,2},{5,3}},"one undo restores original ranges");
    e.redo();check("abab cdcd",{{0,4},{9,5}},"redo restores planned ranges");
    reset("ab cd",{{5,3},{0,2}});duplicate();
    check("abab cdcd",{{9,5},{0,4}},"unsorted primary retains admission and direction");
    reset("a\nb",{{2,2},{0,0}});duplicate();
    check("a\na\nb\nb",{{4,4},{0,0}},"distinct line carets");
    reset(QStringLiteral("a😀b"),{{1,3},{3,2}});duplicate();
    check(QStringLiteral("a😀😀b"),{{1,5},{5,1}},"one scalar duplicate with reversed raw selection");
    e.undo();check(QStringLiteral("a😀b"),{{1,3},{3,2}},"raw scalar duplicate undo");
    e.redo();check(QStringLiteral("a😀😀b"),{{1,5},{5,1}},"scalar duplicate redo");
    reset(QStringLiteral("a😀b"),{{1,3},{1,2}});duplicate();
    check(QStringLiteral("a😀😀b"),{{1,5}},"same normalized duplicate once");
    if(!ok)return 170;
    fprintf(stderr,"DUPLICATE_CURSOR PASS disjoint and scalar-safe ranges, admission, affinity, one undo group\n");
    return 0;
}
static int smoke() {
    if(const int result=duplicateCursorSmoke())return result;
    {
        Editor colors;colors.resize(320,180);colors.setPlainText(QString("line of text\n").repeated(400));
        colors.show();colors.moveCursor(QTextCursor::Start);
        // Initial exposure queues a refresh. Drain it before injecting synthetic
        // format slices so a pending document refresh cannot supersede them.
        QDeadlineTimer deadline(2000);
        auto ready = [&] {
            return colors.windowHandle() && colors.windowHandle()->isExposed()
                && colors.highlight->revisionStyled() && !colors.highlight->visualWorkPending();
        };
        while (!ready() && !deadline.hasExpired())
            QApplication::processEvents(QEventLoop::AllEvents, 2);
        if (!ready()) {
            fprintf(stderr, "Foreground repaint setup timed out before initial styling\n");
            return 141;
        }
        if(!colors.highlight->verifyForegroundRepaintGating())return 141;
        fprintf(stderr,"MyTed visible syntax repaint gating PASS\n");
    }
    // Test the real Editor::suggest entry point: stable borrowed history,
    // changed history, undo, and a pending edit not yet reflected in history.
    {
        Editor completion;
        completion.resize(640, 480);
        completion.show();
        completion.setPlainText("alphabet ALPHA alphanumeric al");
        auto suggest = [&] {
            completion.moveCursor(QTextCursor::End);
            completion.suggest();
            completion.completer->popup()->hide();
            return completion.words->stringList();
        };
        const QStringList initial{"ALPHA", "alphabet", "alphanumeric"};
        if (suggest() != initial)
            return 137;
        QTextCursor edit(completion.document());
        edit.insertText("albatross ");
        const QStringList changed{"ALPHA", "albatross", "alphabet", "alphanumeric"};
        if (suggest() != changed)
            return 138;
        completion.undo();
        if (suggest() != initial)
            return 139;
        // Block the editor's textChanged signal (which updates history), not
        // its document's contentsChange signal. Suggest must see the current
        // document during that pending change.
        completion.blockSignals(true);
        edit = QTextCursor(completion.document());
        edit.insertText("albatross ");
        completion.blockSignals(false);
        if (suggest() != changed)
            return 140;
    }
    if(const int result=linewiseClipboardSmoke())return result;
    Editor e;
    e.setPlainText("a\nb\nc\nd");
    e.selectMatches({{2, 2}, {4, 4}});
    e.lineCommand("moveUp");
    if (e.toPlainText() != "b\nc\na\nd" || e.extra.size() != 1)
        return 130;
    e.lineCommand("indent");
    if (e.toPlainText() != "\tb\n\tc\na\nd")
        return 131;
    e.lineCommand("unindent");
    e.lineCommand("deleteLine");
    if (e.toPlainText() != "a\nd")
        return 132;
    e.undo();
    if (e.toPlainText() != "b\nc\na\nd" || e.extra.size() != 1)
        return 133;
    e.setPlainText(QStringLiteral("Expired\n\u2028\u2028DC"));
    if (e.blockCount() != 4 || e.toPlainText() != "Expired\n\n\nDC")
        return 129;
    e.setPlainText("");
    QApplication::clipboard()->setText(QStringLiteral("A\u2028\u2028DC\u2029B\n"));
    e.paste();
    if (e.blockCount() != 5 || e.toPlainText() != "A\n\nDC\nB\n")
        return 127;
    QKeyEvent newline(QEvent::KeyPress, Qt::Key_Return, Qt::ShiftModifier);
    QApplication::sendEvent(&e, &newline);
    if (e.blockCount() != 6)
        return 128;
    e.setPlainText("one\ntwo\nthree");
    e.moveCursor(QTextCursor::Start);
    e.moveCursor(QTextCursor::Down);
    QKeyEvent copyLine(QEvent::KeyPress, Qt::Key_C, Qt::ControlModifier);
    QKeyEvent cutLine(QEvent::KeyPress, Qt::Key_X, Qt::ControlModifier);
    QApplication::sendEvent(&e, &copyLine);
    if (QApplication::clipboard()->text() != "two\n" || e.toPlainText() != "one\ntwo\nthree")
        return 101;
    QApplication::sendEvent(&e, &cutLine);
    if (e.toPlainText() != "one\nthree" || QApplication::clipboard()->text() != "two\n")
        return 102;
    e.undo();
    if (e.toPlainText() != "one\ntwo\nthree")
        return 103;
    e.clearCursors();
    e.moveCursor(QTextCursor::End);
    QApplication::sendEvent(&e, &cutLine);
    if (e.toPlainText() != "one\ntwo" || QApplication::clipboard()->text() != "three\n")
        return 104;
    e.clearCursors();
    e.setPlainText("one\ntwo\nthree");
    e.moveCursor(QTextCursor::Start);
    e.addVertical(true);
    QApplication::sendEvent(&e, &copyLine);
    if (QApplication::clipboard()->text() != "one\ntwo\n")
        return 105;
    QApplication::sendEvent(&e, &cutLine);
    if (e.toPlainText() != "three")
        return 106;
    e.clearCursors();
    e.setPlainText("abc\ndef");
    e.moveCursor(QTextCursor::Start);
    e.addVertical(true);
    QKeyEvent shiftOnly(QEvent::KeyPress, Qt::Key_Shift, Qt::ShiftModifier);
    QApplication::sendEvent(&e, &shiftOnly);
    if (e.extra.size() != 1)
        return 107;
    QKeyEvent selectRight(QEvent::KeyPress, Qt::Key_Right, Qt::ShiftModifier);
    QApplication::sendEvent(&e, &selectRight);
    if (e.textCursor().selectedText() != "a" || e.cursor(e.extra.first()).selectedText() != "d")
        return 108;
    QApplication::clipboard()->setText("X\nY");
    e.pasteAll();
    if (e.toPlainText() != "Xbc\nYef")
        return 109;
    e.selectLine();
    if (!e.textCursor().hasSelection() || !e.extra.first().hasSelection())
        return 110;
    e.clearCursors();
    e.setPlainText("a\nb");
    e.moveCursor(QTextCursor::Start);
    e.addVertical(true);
    e.duplicate();
    if (e.toPlainText() != "a\na\nb\nb")
        return 111;
    e.clearCursors();
    e.setPlainText("root");
    e.moveCursor(QTextCursor::End);
    e.insertPlainText(" A");
    e.undo();
    e.moveCursor(QTextCursor::End);
    e.insertPlainText(" B");
    auto tree = e.historyJson();
    if (tree["nodes"].toArray().size() != 3)
        return 112;
    e.jumpHistory(1);
    if (e.toPlainText() != "root A")
        return 113;
    e.jumpHistory(2);
    if (e.toPlainText() != "root B")
        return 114;
    {
        Editor restored;
        restored.setPlainText("root B");
        restored.loadHistory(tree);
        restored.jumpHistory(1);
        if (restored.toPlainText() != "root A")
            return 115;
    }
    if (tree["nodes"].toArray()[1].toObject()["offset"].toInt(-1) != 4)
        return 116;
    e.jumpHistory(1);
    e.undo();
    e.redo();
    if (e.toPlainText() != "root A")
        return 123;
    auto cached = e.historyJson();
    if (cached["nodes"].toArray()[0].toObject()["preferred"].toInt() != 1)
        return 124;
    if (e.historyJson() != cached)
        return 125;
    {
        Editor random;
        random.setPlainText("");
        QStringList versions{QString()};
        quint32 seed = 42;
        auto next = [&] {
            seed = seed * 1664525u + 1013904223u;
            return seed;
        };
        for (int i = 0; i < 300; ++i) {
            auto old = random.toPlainText();
            auto c = random.textCursor();
            int pos = int(next() % quint32(old.size() + 1));
            if (pos < old.size() && old[pos].isLowSurrogate())
                --pos;
            c.setPosition(pos);
            random.setTextCursor(c);
            if (i % 3 == 0 && pos < old.size()) {
                c.movePosition(QTextCursor::NextCharacter, QTextCursor::KeepAnchor);
                c.removeSelectedText();
            } else
                c.insertText(i % 2 ? QString("x") : QString::fromUtf8(QByteArray::fromHex("f09f9880")));
            versions.append(random.toPlainText());
            if (random.toPlainText() !=
                random.document()->toRawText().replace(QChar::ParagraphSeparator, '\n'))
                return 118;
        }
        for (int i = 0; i < versions.size(); ++i) {
            random.jumpHistory(i);
            if (random.toPlainText() != versions[i])
                return 119;
        }
    }
    e.setPlainText("hello hello");
    auto c = e.textCursor();
    c.setPosition(0);
    e.setTextCursor(c);
    e.addNext();
    if (e.textCursor().selectionStart() != 0 || e.textCursor().selectionEnd() != 5 || !e.extra.isEmpty())
        return 11;
    QKeyEvent next(QEvent::KeyPress, Qt::Key_D, Qt::ControlModifier);
    QApplication::sendEvent(&e, &next);
    if (e.extra.size() != 1 || e.extra[0].anchor != 6 || e.extra[0].pos != 11)
        return 11;
    QKeyEvent key(QEvent::KeyPress, Qt::Key_X, Qt::NoModifier, "x");
    QApplication::sendEvent(&e, &key);
    if (e.toPlainText() != "x x")
        return 11;
    e.undo();
    if (e.toPlainText() != "hello hello")
        return 12;
    e.clearCursors();
    e.setPlainText("cat12 dog34 cat56");
    auto matches = e.matches(Search("cat[0-9]+"));
    if (matches.size() != 2)
        return 13;
    e.selectMatches(matches);
    QApplication::sendEvent(&e, &key);
    if (e.toPlainText() != "x dog34 x")
        return 14;
    QKeyEvent paste(QEvent::KeyPress, Qt::Key_V, Qt::ControlModifier);
    QApplication::clipboard()->setText("!");
    QApplication::sendEvent(&e, &paste);
    if (e.toPlainText() != "x! dog34 x!")
        return 15;
    e.clearCursors();
    e.setPlainText(QString("cat dog ").repeated(100));
    e.selectMatches(e.matches(Search("cat")));
    e.insertAll("X");
    if (e.toPlainText() != QString("X dog ").repeated(100) || e.extra.size() != 99)
        return 41;
    e.insertAll("!");
    if (e.toPlainText() != QString("X! dog ").repeated(100))
        return 42;
    e.clearCursors();
    e.undo();
    if (e.toPlainText() != QString("X dog ").repeated(100))
        return 43;
    e.undo();
    if (e.toPlainText() != QString("cat dog ").repeated(100))
        return 44;
    e.clearCursors();
    e.setPlainText(QString("cat dog ").repeated(100));
    e.selectMatches(e.matches(Search("cat")));
    e.deleteAll(false, false);
    if (e.toPlainText() != QString(" dog ").repeated(100))
        return 45;
    e.clearCursors();
    e.undo();
    if (e.toPlainText() != QString("cat dog ").repeated(100))
        return 46;
    e.setPlainText("a12 b34");
    if (e.replaceAll(Search("([a-z])([0-9]+)"), "$2-$1", true) != 2 || e.toPlainText() != "12-a 34-b")
        return 47;
    e.undo();
    if (e.toPlainText() != "a12 b34")
        return 48;
    e.setPlainText("a\nb");
    if (e.replaceAll(Search("^"), ">", false) != 2 || e.toPlainText() != ">a\n>b")
        return 49;
    e.clearCursors();
    e.setPlainText("first\nsecond");
    e.moveCursor(QTextCursor::Start);
    e.selectLine();
    if (e.textCursor().selectedText() != QString("first") + QChar::ParagraphSeparator)
        return 51;
    e.clearCursors();
    e.moveCursor(QTextCursor::Start);
    e.duplicate();
    if (e.toPlainText() != "first\nfirst\nsecond")
        return 52;
    e.clearCursors();
    e.setPlainText(QString("cat dog ").repeated(40000));
    e.moveCursor(QTextCursor::End);
    e.insertPlainText("tail");
    if (e.replaceAll(Search("cat"), "X", false) != 40000)
        return 61;
    if (!e.toPlainText().startsWith("X dog "))
        return 62;
    e.undo();
    if (!e.toPlainText().startsWith("cat dog ") || !e.toPlainText().endsWith("tail"))
        return 63;
    e.redo();
    if (!e.toPlainText().startsWith("X dog "))
        return 64;
    e.undo();
    e.undo();
    if (e.toPlainText().endsWith("tail"))
        return 65;
    e.redo();
    e.redo();
    if (!e.toPlainText().startsWith("X dog ") || !e.toPlainText().endsWith("tail"))
        return 66;
    e.undo();
    e.insertPlainText("new");
    QApplication::processEvents();
    e.redo();
    if (e.toPlainText().startsWith("X dog "))
        return 67;
    e.clearCursors();
    e.setPlainText("abcdef");
    QTextCursor a(e.document()), b(e.document());
    a.setPosition(1);
    a.setPosition(4, QTextCursor::KeepAnchor);
    b.setPosition(3);
    b.setPosition(5, QTextCursor::KeepAnchor);
    e.selectMatches({a, b});
    e.insertAll("X");
    if (e.toPlainText() != "aXf")
        return 71;
    e.clearCursors();
    e.setPlainText("a a");
    e.selectMatches(e.matches(Search("a")));
    QInputMethodEvent ime;
    ime.setCommitString(QString::fromUtf8(QByteArray::fromHex("e697a5")));
    QApplication::sendEvent(&e, &ime);
    if (e.toPlainText() != QString::fromUtf8(QByteArray::fromHex("e697a520e697a5")))
        return 72;
    e.clearCursors();
    e.setPlainText("a\nb");
    e.selectMatches(e.matches(Search("^")));
    e.insertAll(">");
    if (e.toPlainText() != ">a\n>b")
        return 73;
    e.clearCursors();
    e.setPlainText("a\nb");
    e.selectAll();
    e.splitLines();
    e.insertAll("X");
    if (e.toPlainText() != "X\nX")
        return 74;
    e.clearCursors();
    auto nbsp = QString::fromUtf8(QByteArray::fromHex("61c2a062"));
    e.setPlainText(nbsp);
    if (e.toPlainText() != nbsp)
        return 81;
    e.clearCursors();
    auto emoji = QString::fromUtf8(QByteArray::fromHex("f09f9880"));
    e.setPlainText((emoji + " cat ").repeated(200));
    e.selectMatches(e.matches(Search("cat")));
    e.insertAll(emoji);
    if (e.toPlainText() != (emoji + " " + emoji + " ").repeated(200))
        return 91;
    e.clearCursors();
    e.setPlainText(QString("cat " + QString(300, 'a') + "\n").repeated(1000));
    auto original = e.toPlainText();
    e.selectMatches(e.matches(Search("cat")));
    e.insertAll("X");
    if (e.toPlainText().count("X") != 1000)
        return 92;
    e.undo();
    if (e.toPlainText() != original)
        return 93;
    e.clearCursors();
    e.setPlainText("a\nb");
    e.moveCursor(QTextCursor::End);
    e.insertPlainText(emoji);
    if (e.toPlainText() != e.document()->toRawText().replace(QChar::ParagraphSeparator, '\n'))
        return 94;
    e.undo();
    if (e.toPlainText() != "a\nb")
        return 95;
    e.redo();
    if (e.toPlainText() != "a\nb" + emoji)
        return 96;
    auto unicode = QString::fromUtf8(
        QByteArray::fromHex("65cc8120e697a5e69cace8aa9e20d8a7d984d8b9d8b1d8a8d98ad8a920f09f98800a"));
    for (QString encoding : {"UTF-8", "UTF-8 BOM", "UTF-16LE", "UTF-16BE", "UTF-32LE", "UTF-32BE"}) {
        for (QString newline : {"LF", "CRLF", "CR"}) {
            auto bytes = encodeText(unicode, encoding, newline);
            QString text, enc, nl;
            if (!decodeText(bytes, text, enc, nl) || enc != encoding || nl != newline)
                return 16;
            text.replace("\r\n", "\n");
            text.replace('\r', '\n');
            if (text != unicode)
                return 17;
            if (encodeText(text, enc, nl) != bytes)
                return 18;
        }
    }
    QString t, enc, nl;
    if (decodeText(QByteArray::fromHex("ff"), t, enc, nl))
        return 19;
    return 0;
}
static bool undoSplicePerf() {
    Editor editor;
    editor.setLineWrapMode(QPlainTextEdit::NoWrap);
    editor.resize(800,500);
    editor.show();
    for (int m : {4,16}) {
        QString text = QStringLiteral("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\n").repeated(m*1024*1024/65);
        editor.setPlainText(text);
        for (int pos : {8, int(text.size()/2), int(text.size()-8)}) {
            QTextCursor cursor(editor.document());
            cursor.setPosition(pos); editor.setTextCursor(cursor);
            const auto original=editor.textCursor().position();
            editor.view(); // Sync the parent revision's cursor before the edit.
            editor.insertPlainText(QStringLiteral("a\U0001F600b\n"));
            const auto changed=editor.document()->toPlainText();
            if(editor.toPlainText()!=changed)return false;
            const auto newpos=editor.textCursor().position();
            QList<qint64> undo,redo;
            for(int i=0;i<8;++i) {
                QElapsedTimer t; t.start(); editor.undo(); undo.append(t.nsecsElapsed()/1000);
                if (editor.document()->toPlainText()!=text || editor.toPlainText()!=text || editor.textCursor().position()!=original) return false;
                t.restart(); editor.redo(); redo.append(t.nsecsElapsed()/1000);
                if (editor.document()->toPlainText()!=changed || editor.toPlainText()!=changed || editor.textCursor().position()!=newpos) return false;
            }
            editor.undo();
            std::sort(undo.begin(),undo.end()); std::sort(redo.begin(),redo.end());
            fprintf(stderr,"undo/redo %dMi UTF16 units offset=%d: median %lld/%lld us max %lld/%lld us\n",m,pos,(long long)undo[4],(long long)redo[4],(long long)undo.last(),(long long)redo.last());
        }
    }
    return true;
}
static bool undoSpliceVisual() {
    Editor editor;
    editor.resize(500,220);
    editor.setCursorWidth(0);
    editor.show();
    const QString initial=QStringLiteral("alpha \U0001F600 beta\nsecond line\nthird line\n");
    editor.setPlainText(initial);
    QTextCursor cursor(editor.document());cursor.setPosition(6);cursor.setPosition(8,QTextCursor::KeepAnchor);
    editor.setTextCursor(cursor);editor.view();
    auto pixels=[&] {
        editor.highlight->waitForHighlight();
        QApplication::processEvents();
        return editor.viewport()->grab().toImage();
    };
    const auto originalPixels=pixels();
    editor.insertPlainText(QStringLiteral("new\U0001F9CA\n"));
    const auto changed=editor.document()->toPlainText();
    const auto changedPosition=editor.textCursor().position();
    const auto changedPixels=pixels();
    if(originalPixels==changedPixels)return false;
    editor.undo();
    if(editor.toPlainText()!=initial||editor.document()->toPlainText()!=initial||
       editor.textCursor().anchor()!=6||editor.textCursor().position()!=8||pixels()!=originalPixels)return false;
    editor.redo();
    if(editor.toPlainText()!=changed||editor.document()->toPlainText()!=changed||
       editor.textCursor().position()!=changedPosition||pixels()!=changedPixels)return false;
    // A pending document edit must use the actual Qt text, not a stale model
    // slice. The older revision remains correct even with signals deferred.
    editor.blockSignals(true);
    QTextCursor pending(editor.document());pending.movePosition(QTextCursor::End);pending.insertText("pending");
    editor.setTextCursor(pending);
    editor.blockSignals(false);
    editor.view();
    const auto retained=editor.historyJson();
    const auto saved=retained["nodes"].toArray().at(retained["current"].toInt()).toObject()["cursors"].toArray().first().toArray();
    if(saved[1].toInt()!=changedPosition)return false;
    editor.undo();
    if(editor.toPlainText()!=initial||editor.document()->toPlainText()!=initial)return false;
    editor.redo();
    return editor.toPlainText()==changed&&editor.document()->toPlainText()==changed;
}
static bool checkpointPerf() {
    constexpr int edits=192;
    for (int m : {4,16}) {
        QString initial;
        initial.resize(m*1024*1024);
        auto *units=initial.data();quint32 seed=19317;
        for(int i=0;i<initial.size();++i) {
            seed^=seed<<13;seed^=seed>>17;seed^=seed<<5;
            units[i]=i%65==64?QChar('\n'):QChar(m==4?'a'+i%23:'!'+seed%90);
        }
        for (int offset : {8,int(initial.size()/2),int(initial.size()-8)}) {
            Editor editor;
            editor.setLineWrapMode(QPlainTextEdit::NoWrap);
            editor.resize(800,500);editor.show();
            editor.highlight->overrideLanguage="Plain Text";
            editor.setPlainText(initial);
            QTextCursor c(editor.document());c.setPosition(offset);editor.setTextCursor(c);
            editor.highlight->waitForHighlight();QApplication::processEvents();
            QList<qint64> times;
            for(int i=0;i<edits;++i) {
                QKeyEvent key(QEvent::KeyPress,Qt::Key_X,Qt::NoModifier,"x");
                QElapsedTimer timer;timer.start();QApplication::sendEvent(&editor,&key);
                times.append(timer.nsecsElapsed()/1000);
                if((i+1)%16==0)QApplication::processEvents();
            }
            auto expected=[&](int n){auto text=initial;text.insert(offset,QString(n,QChar('x')));return text;};
            if(editor.toPlainText()!=expected(edits)||editor.document()->toPlainText()!=expected(edits))return false;
            auto tree=editor.historyJson();auto nodes=tree["nodes"].toArray();
            if(nodes.size()!=edits+1)return false;
            int checkpoints=0;qsizetype encoded=0;
            for(const auto &node:nodes){auto rev=node.toObject();encoded+=rev["text"].toString().size();
                if(rev["offset"].toInt(-1)<0)++checkpoints;}
            QList<qint64> sorted=times;std::sort(sorted.begin(),sorted.end());
            fprintf(stderr,"typing %dMi UTF16 offset=%d p50=%lld p95=%lld p99=%lld max=%lld us; edits64/128/192=%lld/%lld/%lld us; snapshots=%d payload=%lld bytes\n",m,offset,
                (long long)sorted[edits/2],(long long)sorted[edits*95/100],(long long)sorted[edits*99/100],(long long)sorted.last(),
                (long long)times[63],(long long)times[127],(long long)times[191],checkpoints,(long long)encoded);
            tree={};nodes={};
            for(int target:{1,191,63,127}) {
                QElapsedTimer timer;timer.start();editor.jumpHistory(target);auto elapsed=timer.nsecsElapsed()/1000;
                if(editor.toPlainText()!=expected(target)||editor.document()->toPlainText()!=expected(target))return false;
                fprintf(stderr,"branch %dMi offset=%d target=%d %lld us\n",m,offset,target,(long long)elapsed);
            }
        }
    }
    return true;
}
static bool checkpointExtraPerf() {
    for (bool scattered : {true,false}) {
        const int edits=scattered?192:1024;
        QString initial;initial.resize(16*1024*1024);
        auto *units=initial.data();quint32 seed=19317;
        for(int i=0;i<initial.size();++i) {
            seed^=seed<<13;seed^=seed>>17;seed^=seed<<5;
            units[i]=i%65==64?QChar('\n'):QChar(scattered?'!'+seed%90:'a'+i%23);
        }
        Editor editor;editor.setLineWrapMode(QPlainTextEdit::NoWrap);
        editor.resize(800,500);editor.show();editor.highlight->overrideLanguage="Plain Text";
        editor.setPlainText(initial);
        QTextCursor c(editor.document());c.setPosition(8);editor.setTextCursor(c);
        editor.highlight->waitForHighlight();QApplication::processEvents();
        QList<qint64> times;
        for(int i=0;i<edits;++i) {
            if(scattered){c=editor.textCursor();c.setPosition(i%2?16:8);editor.setTextCursor(c);}
            QKeyEvent key(QEvent::KeyPress,Qt::Key_X,Qt::NoModifier,"x");
            QElapsedTimer timer;timer.start();QApplication::sendEvent(&editor,&key);
            times.append(timer.nsecsElapsed()/1000);
            if((i+1)%16==0)QApplication::processEvents();
        }
        auto expected=[&](int n){
            auto text=initial;
            if(scattered) {
                for(int i=0;i<n;++i)text.insert(i%2?16:8,QChar('x'));
            } else {
                text.insert(8,QString(n,QChar('x')));
            }
            return text;
        };
        if(editor.toPlainText()!=expected(edits)||editor.document()->toPlainText()!=expected(edits))return false;
        auto tree=editor.historyJson();auto nodes=tree["nodes"].toArray();
        if(nodes.size()!=edits+1)return false;
        int checkpoints=0;qsizetype encoded=0;
        for(const auto &node:nodes){auto rev=node.toObject();encoded+=rev["text"].toString().size();
            if(rev["offset"].toInt(-1)<0)++checkpoints;}
        QList<qint64> sorted=times;std::sort(sorted.begin(),sorted.end());
        fprintf(stderr,"%s %d edits p50=%lld p95=%lld p99=%lld max=%lld us; edits64/128/last=%lld/%lld/%lld us; snapshots=%d payload=%lld bytes\n",
            scattered?"scattered":"long contiguous",edits,(long long)sorted[edits/2],(long long)sorted[edits*95/100],(long long)sorted[edits*99/100],(long long)sorted.last(),
            (long long)times[63],(long long)times[127],(long long)times.last(),checkpoints,(long long)encoded);
        tree={};nodes={};
        for(int target:{1,edits-1,edits/2-1,edits}) {
            QElapsedTimer timer;timer.start();editor.jumpHistory(target);auto elapsed=timer.nsecsElapsed()/1000;
            if(editor.toPlainText()!=expected(target)||editor.document()->toPlainText()!=expected(target))return false;
            fprintf(stderr,"%s branch target=%d %lld us\n",scattered?"scattered":"long contiguous",target,(long long)elapsed);
        }
    }
    return true;
}
static std::optional<int> runWindowChecks(QApplication &app) {
    if(qEnvironmentVariableIsSet("MYTED_LAUNCHER_ASSET_SMOKE")){
        QFile embedded(":/myted.svg"),installed(qEnvironmentVariable("MYTED_LAUNCHER_ASSET_SMOKE"));
        if(!embedded.open(QIODevice::ReadOnly)||!installed.open(QIODevice::ReadOnly))return 163;
        const auto svg=embedded.readAll();
        if(svg.isEmpty()||svg!=installed.readAll())return 163;
        if(app.windowIcon().isNull())return 163;
        const QIcon packaged(installed.fileName()),fallback(":/myted.svg");
        auto rendersLike=[&](const QIcon &icon,const QIcon &expected){
            if(icon.isNull()||expected.isNull())return false;
            for(int size:{16,32,64}){
                const auto actual=icon.pixmap(size,size).toImage();
                const auto wanted=expected.pixmap(size,size).toImage();
                if(actual.isNull()||wanted.isNull()||actual!=wanted||
                   actual.pixelColor(actual.width()/2,actual.height()/2).alpha()==0)return false;
            }
            return true;
        };
        if(!rendersLike(fallback,packaged))return 163;

        // Exercise the same startup resolver in an isolated icon search root,
        // never depend on an older globally installed icon or user's override.
        QTemporaryDir theme;
        if(!theme.isValid())return 163;
        QIcon::setThemeSearchPaths({theme.path()});
        QIcon::setFallbackSearchPaths({});
        QIcon::setFallbackThemeName(QString());
        QIcon::setThemeName("myted-test-empty");
        if(QIcon::hasThemeIcon("myted"))return 163;
        app.setWindowIcon(launcherIcon());
        if(!rendersLike(app.windowIcon(),fallback))return 163;
        QDir root(theme.path());
        if(!root.mkpath("hicolor/scalable/apps"))return 163;
        QFile index(root.filePath("hicolor/index.theme"));
        const QByteArray metadata("[Icon Theme]\nName=Hicolor\nDirectories=scalable/apps\n"
                                  "[scalable/apps]\nSize=64\nType=Scalable\nMinSize=16\nMaxSize=64\n"
                                  "Context=Applications\n");
        if(!index.open(QIODevice::WriteOnly)||index.write(metadata)!=metadata.size())return 163;
        index.close();
        if(!QFile::copy(installed.fileName(),root.filePath("hicolor/scalable/apps/myted.svg")))return 163;
        QIcon::setThemeName("hicolor");
        if(!QIcon::hasThemeIcon("myted"))return 163;
        app.setWindowIcon(launcherIcon());
        if(app.windowIcon().name()!="myted"||!rendersLike(app.windowIcon(),packaged))return 163;
        fprintf(stderr,"LAUNCHER_ASSET PASS packaged SVG equals embedded fallback, both theme and fallback rendered at 16/32/64 pix\n");
        return 0;
    }
    if(qEnvironmentVariableIsSet("MYTED_EDITING_SMOKE")){
        QtChecks checks;
        if(!checks.pairedDelimiterSmoke())return 165;
        if(const int result=linewiseClipboardSmoke())return result;
        if(const int result=packagedScalarClipboardSmoke())return result;
        if(const int result=packagedBorrowedHistorySmoke())return result;
        if(!checks.smartReturnSmoke())return 166;
        if(!checks.repeatedSelectionSmoke())return 167;
        if(const int result=wordDragBoundarySmoke())return result;
        if(const int result=duplicateCursorSmoke())return result;
        fprintf(stderr,"EDITING_GROUP PASS paired delimiters, linewise clipboard, smart Return, repeated selection, duplicate ranges\n");
        return 0;
    }
    if(qEnvironmentVariableIsSet("MYTED_NATIVE_TEXT_PAYLOAD_SMOKE"))return QtChecks().nativeTextPayloadSmoke()?0:168;
    if(qEnvironmentVariableIsSet("MYTED_REPLACE_ALL_IDENTITY_SMOKE"))return QtChecks().replaceAllIdenticalSmoke()?0:168;
    if(qEnvironmentVariableIsSet("MYTED_DOCUMENT_SWAP_MODIFIED_SMOKE"))return QtChecks().wholeDocumentModifiedSignalSmoke()?0:168;
    if(qEnvironmentVariableIsSet("MYTED_PHYSICAL_DELETE_SMOKE"))return QtChecks().physicalDeleteSmoke()?0:168;
    if(qEnvironmentVariableIsSet("MYTED_NATIVE_DELETE_SMOKE"))return QtChecks().nativeDeleteSmoke()?0:168;
    if(qEnvironmentVariableIsSet("MYTED_PAIRED_DELIMITER_SMOKE"))return QtChecks().pairedDelimiterSmoke()?0:165;
    if(qEnvironmentVariableIsSet("MYTED_DUPLICATE_CURSOR_SMOKE"))return duplicateCursorSmoke();
    if(qEnvironmentVariableIsSet("MYTED_WORD_DRAG_SMOKE"))return wordDragBoundarySmoke();
    if(qEnvironmentVariableIsSet("MYTED_MENU_NAVIGATION_SMOKE"))return QtChecks().menuNavigationSmoke()?0:156;
    if(qEnvironmentVariableIsSet("MYTED_LAYOUT_EDGE_SMOKE"))return QtChecks().layoutEdgeSmoke()?0:154;
    if(qEnvironmentVariableIsSet("MYTED_SLIM_STYLE_SMOKE"))return QtChecks().slimStyleSmoke()?0:155;
    if(qEnvironmentVariableIsSet("MYTED_TAB_LIFETIME_SMOKE"))return QtChecks().tabLifetimeSmoke()?0:147;
    if (qEnvironmentVariableIsSet("MYTED_RECOVERY_WRITE_PERF"))
        return QtChecks().recoveryWritePerf() ? 0 : 149;
    if (qEnvironmentVariableIsSet("MYTED_CHECKPOINT_EXTRA"))
        return checkpointExtraPerf() ? 0 : 148;
    if (qEnvironmentVariableIsSet("MYTED_CHECKPOINT_PERF"))
        return checkpointPerf() ? 0 : 147;
    if (qEnvironmentVariableIsSet("MYTED_UNDO_SPLICE_VISUAL"))
        return undoSpliceVisual() ? 0 : 146;
    if (qEnvironmentVariableIsSet("MYTED_UNDO_SPLICE_PERF"))
        return undoSplicePerf() ? 0 : 145;
    if(qEnvironmentVariableIsSet("MYTED_PAGED_SHIFT_WHEEL_SMOKE"))return QtChecks().pagedShiftWheelSmoke()?0:164;
    if (qEnvironmentVariableIsSet("MYTED_SCROLL_END_SMOKE"))
        return QtChecks().scrollEndSmoke() ? 0 : 136;
    if (qEnvironmentVariableIsSet("MYTED_SCROLL_SMOKE"))
        return QtChecks().scrollSmoke() ? 0 : 135;
    if (qEnvironmentVariableIsSet("MYTED_PAGE_HISTORY_SMOKE"))
        return QtChecks().pageHistorySmoke() ? 0 : 126;
    if (qEnvironmentVariableIsSet("MYTED_MANY_LINES_SMOKE"))
        return QtChecks().manyLinesSmoke() ? 0 : 122;
    if(qEnvironmentVariableIsSet("MYTED_LONG_LINE_HIGHLIGHT_SMOKE"))return QtChecks().longLineHighlightSmoke()?0:158;
    if (qEnvironmentVariableIsSet("MYTED_VIEWPORT_SYNTAX_SMOKE"))
        return QtChecks().viewportSyntaxSmoke() ? 0 : 121;
    if (qEnvironmentVariableIsSet("MYTED_SYNTAX_SMOKE"))
        return QtChecks().syntaxSmoke() ? 0 : 120;
    if(qEnvironmentVariableIsSet("MYTED_LITERAL_PERF"))return QtChecks().literalSearchPerfSmoke()?0:144;
    if(qEnvironmentVariableIsSet("MYTED_METADATA_SMOKE"))return QtChecks().metadataCheckpointSmoke()?0:143;
    if(qEnvironmentVariableIsSet("MYTED_SAVE_ALL_SMOKE"))return QtChecks().saveAllCheckpointSmoke()?0:169;
    if(qEnvironmentVariableIsSet("MYTED_SEARCH_COUNT_COALESCING"))return QtChecks().searchCountCoalescingSmoke()?0:153;
    if(qEnvironmentVariableIsSet("MYTED_THEME_REGIONS_SMOKE"))return QtChecks().themeRegionsSmoke()?0:152;
    if(qEnvironmentVariableIsSet("MYTED_THEME_VISIBILITY_SMOKE"))return QtChecks().themeVisibilitySmoke()?0:152;
    if(qEnvironmentVariableIsSet("MYTED_PIXEL_SCROLL_SMOKE"))return QtChecks().pixelScrollSmoke()?0:151;
    if(qEnvironmentVariableIsSet("MYTED_MULTICURSOR_PROJECTION_SMOKE"))return QtChecks().multicursorProjectionSmoke()?0:162;
    if(qEnvironmentVariableIsSet("MYTED_GRAPH_TOPOLOGY_PERF"))return QtChecks().graphTopologyPerf()?0:150;
    if(qEnvironmentVariableIsSet("MYTED_ROOT_SEED_SMOKE"))return QtChecks().rootSeedSmoke()?0:156;
    if(qEnvironmentVariableIsSet("MYTED_HISTORY_PERF_SMOKE"))return QtChecks().historyPerfSmoke()?0:142;
    if (qEnvironmentVariableIsSet("MYTED_HISTORY_SMOKE"))
        return QtChecks().historyGraphSmoke() ? 0 : 117;
    if (qEnvironmentVariableIsSet("MYTED_SEARCH_SMOKE"))
        return QtChecks().searchPanelSmoke() ? 0 : 99;
    if (qEnvironmentVariableIsSet("MYTED_SPARSE_EDIT_SMOKE"))
        return QtChecks().sparseEditSmoke() ? 0 : 98;
    if(qEnvironmentVariableIsSet("MYTED_MAPPED_LINEWISE_SMOKE"))return QtChecks().mappedLinewiseSmoke()?0:167;
    if (qEnvironmentVariableIsSet("MYTED_MAPPED_EDIT_SMOKE"))
        return QtChecks().mappedEditSmoke() ? 0 : 97;
    if (qEnvironmentVariableIsSet("MYTED_LARGE_SMOKE"))
        return QtChecks().largeSmoke() ? 0 : 85;
    if(qEnvironmentVariableIsSet("MYTED_SEARCH_OWNERSHIP_SMOKE"))
        return QtChecks().mappedSearchOwnershipSmoke()?0:168;
    if(qEnvironmentVariableIsSet("MYTED_NATIVE_FILE_DROP_SMOKE"))return QtChecks().nativeFileDropSmoke()?0:166;
    if(qEnvironmentVariableIsSet("MYTED_FILE_DROP_COPY_SMOKE"))return QtChecks().fileDropCopySmoke()?0:165;
    if (qEnvironmentVariableIsSet("MYTED_FILE_SMOKE"))
        return QtChecks().fileSmoke() ? 0 : 134;
    if (qEnvironmentVariableIsSet("MYTED_ARCHIVE_SMOKE"))
        return QtChecks().archiveSmoke() ? 0 : 84;
    if (qEnvironmentVariableIsSet("MYTED_INTERACTION_SMOKE"))
        return QtChecks().interactionSmoke() ? 0 : 83;
    if (qEnvironmentVariableIsSet("MYTED_REFRESH_CHECK"))
        return QtChecks().refreshFixture() ? 0 : 82;
    if(qEnvironmentVariableIsSet("MYTED_SECONDARY_DIALOG_SMOKE"))return QtChecks().secondaryDialogSmoke()?0:157;
    if (qEnvironmentVariableIsSet("MYTED_DIALOG_SCREENSHOT"))
        return QtChecks().dialogSmoke() ? 0 : 55;
    if (qEnvironmentVariableIsSet("MYTED_RECOVERY_CHECK"))
        return QtChecks().recoveryFixture() ? 0 : 33;
    if (qEnvironmentVariableIsSet("MYTED_CRASH_FIXTURE")) {
        QtChecks w;
        w.crashFixture();
        return app.exec();
    }
    if (qEnvironmentVariableIsSet("MYTED_LAYOUT_SMOKE"))
        return QtChecks().layoutSmoke() ? 0 : 21;
    return std::nullopt;
}
