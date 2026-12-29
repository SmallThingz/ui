#pragma once
#include <QCoreApplication>
#include <QFileInfo>
#include <QStringList>
#include <QDir>
#ifdef MYFM_NATIVE_QA
#include <QFile>
#include <unistd.h>
#endif
namespace CoreWorker {
#ifdef MYFM_NATIVE_QA
// The current executable, not a split worker alias, defines an owned QA
// layout. Installed MyFM never admits the private mock path.
inline QString qaFixtureRoot(){
    const auto binary=QFileInfo(QCoreApplication::applicationFilePath()).canonicalFilePath();
    if(binary.isEmpty()||binary==QStringLiteral("/usr/bin/myfm"))return {};
    const QFileInfo executable(binary);if(executable.fileName()!=QStringLiteral("myfm")||!executable.isFile()||!executable.isExecutable())return {};
    auto dir=executable.absoluteDir();
    if(dir.dirName()==QStringLiteral("qa")){if(!dir.cdUp()||dir.dirName()!=QStringLiteral("build"))return {};}
    else if(dir.dirName()!=QStringLiteral("build")&&dir.dirName()!=QStringLiteral("bin"))return {};
    if(!dir.cdUp())return {};const auto root=dir.canonicalPath();
    if(root.isEmpty()||root==QStringLiteral("/")||QFileInfo(root).ownerId()!=geteuid())return {};
    return root;
}
// All native QA fixtures and screenshots use the same owned project scratch
// directory, independent of the executable's build/qa versus relocated layout.
inline QString qaScratchRoot(){
    const auto root=qaFixtureRoot();if(root.isEmpty())return {};
    const QFileInfo scratch(root+QStringLiteral("/.tmp"));
    if(!scratch.isDir()||scratch.isSymLink()||scratch.ownerId()!=geteuid()||scratch.canonicalFilePath()!=root+QStringLiteral("/.tmp"))return {};
    return scratch.canonicalFilePath();
}
inline QString qaScratchPath(const QString&leaf){
    const auto root=qaScratchRoot();if(root.isEmpty()||leaf.isEmpty()||leaf.contains('/')||leaf==QStringLiteral(".")||leaf==QStringLiteral(".."))return {};
    return root+QStringLiteral("/")+leaf;
}
inline QString qaMockWorker(){
    const auto root=qaFixtureRoot(),fixture=qEnvironmentVariable("MYFM_TEST_CORE");
    if(root.isEmpty()||fixture.isEmpty())return {};
    const QFileInfo mock(fixture);const auto canonical=mock.canonicalFilePath();
    const bool named=canonical==root+QStringLiteral("/target/qa/myfm")||canonical==root+QStringLiteral("/target/release/myfm-core")||canonical==root+QStringLiteral("/lib/myfm/myfm-core");
    if(!named||!mock.isFile()||mock.isSymLink()||!mock.isExecutable()||mock.ownerId()!=geteuid()||(mock.permissions()&(QFileDevice::WriteGroup|QFileDevice::WriteOther)))return {};
    QFile owned(canonical);if(!owned.open(QIODevice::ReadOnly)||owned.read(2)!="#!")return {};
    return canonical;
}
#endif
// All installed worker commands are explicitly the same executable. The
// kernel resolves /proc/self/exe in the child, preserving the running code
// identity even across an atomic package upgrade.
inline QString program(){
#ifdef MYFM_NATIVE_QA
    const auto mock=qaMockWorker();if(!mock.isEmpty())return mock;
#endif
    return QStringLiteral("/proc/self/exe");
}
#ifdef MYFM_NATIVE_QA
inline bool qaWorkerMatches(const QString&root,const QString&worker){
    if(root.isEmpty()||root!=qaFixtureRoot())return false;
    const auto expected=program(),actual=QFileInfo(worker).canonicalFilePath();
    if(actual.isEmpty())return false;
    if(expected==QStringLiteral("/proc/self/exe"))
        return worker==expected&&actual==QFileInfo(QCoreApplication::applicationFilePath()).canonicalFilePath();
    return worker==expected&&actual==expected;
}
#endif
inline QStringList args(QStringList values){values.prepend(QStringLiteral("--core"));return values;}
}
