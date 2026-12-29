#pragma once
#include <QCoreApplication>
#include <QFileInfo>
#include <QStringList>
#include <QDir>
namespace CoreWorker {
// All installed worker commands are explicitly the same executable. The
// kernel resolves /proc/self/exe in the child, preserving the running code
// identity even across an atomic package upgrade.
inline QString program(){
#ifdef MYFM_NATIVE_QA
    const auto binary=QFileInfo(QCoreApplication::applicationFilePath()).canonicalFilePath();
    if(binary==QStringLiteral("/usr/bin/myfm"))return QStringLiteral("/proc/self/exe");
    // Noninstalled qualification binaries can explicitly select their owned
    // mock peer. Installed MyFM will never honor this fixture variable.
    const auto fixture=qEnvironmentVariable("MYFM_TEST_CORE");
    if(!fixture.isEmpty()){
        const QFileInfo mock(fixture);const auto root=QFileInfo(binary).absolutePath()+QStringLiteral("/../");
        const auto canonical=mock.canonicalFilePath();
        if(mock.isFile()&&!mock.isSymLink()&&mock.isExecutable()&&(canonical==QDir::cleanPath(root+QStringLiteral("target/release/myfm-core"))||canonical==QDir::cleanPath(root+QStringLiteral("lib/myfm/myfm-core"))))return canonical;
    }
#endif
    return QStringLiteral("/proc/self/exe");
}
inline QStringList args(QStringList values){values.prepend(QStringLiteral("--core"));return values;}
}
