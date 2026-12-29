#pragma once
#include <algorithm>
#include <cstdint>
#include <memory>
#include <QLockFile>
#include <QtWidgets>
#include <QtConcurrent>
#include <QStringConverter>
// Rust supplies length-delimited native text, not encoded file streams.
// Qt's fromUtf16/fromUtf8 strip initial BOMs (and UTF-16 may byte-swap).
inline QString textFromNativeUtf16(const ushort *data,size_t len){
    return QString(reinterpret_cast<const QChar*>(data),qsizetype(len));
}
inline QString textFromUtf8Payload(const char *data,size_t len){
    QStringDecoder decoder(QStringDecoder::Utf8,
        QStringConverter::Flag::ConvertInitialBom|QStringConverter::Flag::Stateless);
    return decoder(QByteArrayView(data,qsizetype(len)));
}
struct Bytes {
    const char *ptr;
    size_t len;
};
extern "C" void search_run(Bytes, Bytes, unsigned, unsigned, int, int, Bytes, void *,
                           void (*)(void *, int, const int *, size_t, const char *, size_t));
extern "C" void search_literal_utf16(const ushort *,size_t,const ushort *,size_t,unsigned,int,int,void *,
                                      void (*)(void *,int,const int *,size_t,const char *,size_t));
struct SearchResult {
    int count = -1;
    QList<int> ranges;
    QString output;
};
struct Search {
    QString pattern;
    unsigned flags;
    Search(QString p, bool regex = true, bool sensitive = true, bool whole = false)
        : pattern(p), flags(regex | (sensitive << 1) | (whole << 2)) {}
    enum Mode { Count, All, Next, Previous, Replace, ReplaceAll };
    SearchResult run(QStringView text, Mode mode, QTextCursor cursor = {},
                     const QString &value = {}) const {
        SearchResult result;
        auto receive=[](void *ctx, int count, const int *ranges, size_t n, const char *data, size_t size) {
            auto &out = *static_cast<SearchResult *>(ctx);
            out.count = count;
            if (n) out.ranges = QList<int>(ranges, ranges + n);
            if (size) out.output = textFromUtf8Payload(data,size);
        };
        const auto start=cursor.isNull()?0:cursor.selectionStart(),end=cursor.isNull()?0:cursor.selectionEnd();
        // Invalid UTF-16 follows Qt's original UTF-8 replacement behavior.
        if(flags==2&&mode<=Previous&&pattern.isValidUtf16()){
            if(mode==Next||text.isValidUtf16()){
                search_literal_utf16(reinterpret_cast<const ushort*>(text.utf16()),size_t(text.size()),pattern.utf16(),size_t(pattern.size()),mode,start,end,&result,receive);
                // A successful forward match only observes its prefix. Validate
                // that prefix rather than walking the entire document before
                // finding a nearby match. Wrapped/no-match queries observe all.
                if(mode!=Next||(result.ranges.size()==2&&result.ranges[0]>=end
                    ?text.left(result.ranges[1]).isValidUtf16():text.isValidUtf16())) return result;
                result=SearchResult{};
            }
        }
        auto source = text.toUtf8(), query = pattern.toUtf8(), replacement = value.toUtf8();
        auto bytes = [](const QByteArray &s) { return Bytes{s.constData(), size_t(s.size())}; };
        search_run(bytes(source),bytes(query),flags,mode,start,end,bytes(replacement),&result,receive);
        return result;
    }
};
extern "C" {
char *instance_lock_path();
bool instance_forward(const char *);
void *instance_bind(int *);
char *instance_ready(void *);
void instance_free(void *);
}
struct Preferences {
    int fontSize;
    bool dark, systemTitle, lineNumbers, wrap;
};
struct EditorView {
    void *history;
    const void *pager;
    const char *syntax;
    bool dirty;
};
extern "C" {
void *workspace_new();
void workspace_free(void *);
char *workspace_load(void *);
char *workspace_add(void *, const char *);
void workspace_move(void *, size_t, size_t);
char *workspace_open(void *, const char *);
char *workspace_write(void *, size_t, const char *, EditorView *, bool, bool);
char *workspace_rename(void *, size_t, const char *);
Preferences workspace_preferences(void *, const char *, bool);
size_t workspace_cycle(const void *, size_t, bool);
size_t grapheme_count(const void *, size_t, size_t);
int workspace_poll(void *);
bool workspace_persist(void *, int, EditorView *, size_t, bool, int, bool);
char *workspace_snapshot(const void *, size_t, EditorView *);
char *archive_take(void *, int);
char *archive_peek(const void *, int);
bool archive_consume(void *, int, const char *);
char *archive_list(const void *);
void history_sync(void *, const int *, size_t);
}
extern "C" char *complete(const char *, const char *);
extern "C" char *complete_utf16(const ushort *, size_t, const ushort *, size_t);
extern "C" void release_string(char *);
extern "C" {
char *editor_command(const void *, const int *, size_t, const char *);
bool editor_scalar_ranges(const void *, int *, size_t);
const ushort *history_text(const void *, size_t *);
void *history_new();
void history_free(void *);
void history_saved(void *);
unsigned history_actions(const void *);
bool history_record(void *, const ushort *, size_t, int, size_t, size_t, const char *, const int *, size_t);
bool history_load(void *, const char *);
char *history_export(void *, const int *, size_t);
struct HistoryGraphRow {int parent,lane; unsigned char time[8],hasChild,padding[3];};
static_assert(sizeof(HistoryGraphRow)==20);
struct HistoryGraphView {const HistoryGraphRow *rows; size_t count; int current,saved,lanes; unsigned flags;};
static_assert(sizeof(HistoryGraphView)==sizeof(void*)+sizeof(size_t)+4*sizeof(int));
struct HistoryGraphLabel {char bytes[32]; size_t len;};
enum HistoryGraphFlag : unsigned {GraphReset=1,GraphAppended=2,GraphChanged=4};
void *history_graph_new();
void history_graph_free(void *);
HistoryGraphView history_graph_sync(void *,const void *,bool);
HistoryGraphView history_graph_clear(void *);
#ifdef MYTED_QA_FIXTURES
uint64_t history_graph_qa_imported(const void *);
#endif
void history_graph_visit(const void *,int,int,void *,void (*)(void *,int));
HistoryGraphLabel history_graph_label(const void *,size_t);
struct HistoryJump {const ushort *data; size_t offset, removed, inserted; char *state;};
bool history_jump(void *, int, const int *, size_t, const ushort *, size_t, HistoryJump *);
}
extern "C" size_t utf16_words(const ushort *, size_t);
struct EditSpan {
    int start, end, offset, len, caret, primary;
};
struct PlanView {
    const EditSpan *edits;
    size_t count;
    const ushort *text;
    size_t len;
    bool replaceDocument, combined;
};
struct Selection {
    int anchor, pos;
    Selection(int a, int b) : anchor(a), pos(b) {}
    Selection(const QTextCursor &c) : anchor(c.anchor()), pos(c.position()) {}
    bool hasSelection() const { return anchor != pos; }
};
extern "C" {
void *edit_prepare(const void *, const int *, size_t, const ushort *, size_t, bool, bool, PlanView *);
void *edit_prepare_newline(const void *, const int *, size_t, PlanView *);
void edit_free(void *);
size_t cursor_unique(Selection *, size_t);
size_t cursor_toggle(Selection *, size_t, int);
size_t cursor_edge(const Selection *, size_t, bool);
void cursor_adjust(Selection *, size_t, int, int, int);
}
static QByteArray take(char *p) {
    QByteArray s(p);
    release_string(p);
    return s;
}
static QJsonObject object(char *data) {
    return QJsonDocument::fromJson(take(data)).object();
}

extern "C" char *decode_file(const char *, size_t);
extern "C" char *encode_file(const char *, size_t, const char *, const char *, size_t *);
extern "C" void free_bytes(char *, size_t);
extern "C" {
struct LinewiseView {
    const ushort *prefix; size_t prefixLen;
    const ushort *suffix; size_t suffixLen;
    const int *positions; size_t count;
    const char *clipboard; size_t clipboardLen;
    PlanView edit; bool hasEdit;
};
void *pager_new();
void *pager_linewise_snapshot(const void *,const void *,const char *,const int *,size_t,int,const ushort *,size_t,char **);
void pager_linewise_snapshot_free(void *);
void *pager_linewise_plan(const void *,char **);
void pager_linewise_view(const void *,LinewiseView *);
void pager_linewise_free(void *);
char *pager_linewise_commit(void *,void *,const char *,void *);
char *pager_reopen_exact(void *,const char *,const char *);
void pager_free(void *);
char *pager_run(void *, const char *, qint64, const void *);
char *pager_run_search(void *, const char *, const void *, const void *);
bool pager_restore(void *, const char *);
quint64 pager_origin(const void *, const void *, size_t);
}
extern "C" qint64 large_search(const char *, const char *, size_t, quint64, bool,
                               bool (*)(void *, quint64, quint64), void *);
extern "C" void *large_search_owned(const char *,const char *,size_t,quint64,bool,
                                    bool (*)(void *,quint64,quint64),void *,char **);
extern "C" void large_search_hit_free(void *);
static bool decodeText(const QByteArray &bytes, QString &text, QString &encoding, QString &newline) {
    auto *decoded = decode_file(bytes.constData(), bytes.size());
    if (!decoded)
        return false;
    auto result = QJsonDocument::fromJson(take(decoded)).object();
    text = result["text"].toString();
    encoding = result["encoding"].toString();
    newline = result["newline"].toString();
    return !encoding.isEmpty();
}
static QByteArray encodeText(const QString &text, const QString &encoding, const QString &newline) {
    auto utf8 = text.toUtf8();
    size_t len = 0;
    auto *data = encode_file(utf8.constData(), utf8.size(), encoding.toUtf8().constData(),
                             newline.toUtf8().constData(), &len);
    QByteArray bytes(data, len);
    free_bytes(data, len);
    return bytes;
}
extern "C" char *syntax_languages();
extern "C" void *syntax_cache_new();
extern "C" void syntax_cache_free(void *);
extern "C" void syntax_cache_release_hidden(void *);
extern "C" char *syntax_cached(void *, const char *, const char *, bool);

struct SyntaxSpan { uint32_t start,length,rgb; };
extern "C" void syntax_batch_utf16(void *,const char *,const ushort *,size_t,bool,
    const void *,bool (*)(const void *),void *,void (*)(void *,const char *,const SyntaxSpan *,size_t));
