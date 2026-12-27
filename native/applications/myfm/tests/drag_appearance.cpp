#include "../drag_appearance.hpp"
#include <cstdio>
#include <cstdlib>
#include <QtMath>
#define CHECK(x) do{if(!(x)){std::fprintf(stderr,"drag appearance line %d\n",__LINE__);std::abort();}}while(false)

static QIcon folderIcon(){
 QPixmap p(48,48);p.fill(Qt::transparent);QPainter q(&p);
 q.fillRect(QRect(4,12,40,31),QColor("#b99536"));q.fillRect(QRect(4,8,19,8),QColor("#b99536"));
 q.fillRect(QRect(6,18,36,23),QColor("#e4be63"));q.end();return QIcon(p);
}
static QIcon fileIcon(){
 QPixmap p(48,48);p.fill(Qt::transparent);QPainter q(&p);
 q.fillRect(QRect(11,4,26,40),QColor("#d6dce9"));q.fillRect(QRect(12,5,24,38),QColor("#edf1f8"));
 q.setPen(QColor("#62718b"));for(int y:{15,20,25,30})q.drawLine(16,y,31,y);q.end();return QIcon(p);
}
static QPixmap photo(){
 QPixmap p(96,54);p.fill(QColor("#467dba"));QPainter q(&p);
 q.fillRect(QRect(0,30,96,24),QColor("#b18c4d"));q.setPen(Qt::NoPen);q.setBrush(QColor("#e4c45d"));
 q.drawEllipse(QRect(66,7,15,15));q.end();return p;
}
static QPalette paletteFor(bool dark){
 QPalette p;
 p.setColor(QPalette::Window,dark?QColor("#283039"):QColor("#f3f5f7"));
 p.setColor(QPalette::WindowText,dark?QColor("#f5f6f7"):QColor("#20262c"));
 p.setColor(QPalette::Base,dark?QColor("#1e242c"):QColor("#ffffff"));
 p.setColor(QPalette::Text,p.color(QPalette::WindowText));
 p.setColor(QPalette::Mid,dark?QColor("#64717d"):QColor("#a2adb7"));
 p.setColor(QPalette::Highlight,dark?QColor("#4478a9"):QColor("#2867a5"));
 p.setColor(QPalette::HighlightedText,Qt::white);return p;
}
static int colorPixels(const QImage&im,const QColor&color,QRect rect,int tolerance=4){
 int n=0;rect=rect.intersected(im.rect());
 for(int y=rect.top();y<=rect.bottom();++y)for(int x=rect.left();x<=rect.right();++x){
  const auto c=im.pixelColor(x,y);
  if(c.alpha()>200&&qAbs(c.red()-color.red())<=tolerance&&qAbs(c.green()-color.green())<=tolerance&&qAbs(c.blue()-color.blue())<=tolerance)++n;
 }
 return n;
}
static QRect scaled(QRect r,qreal dpr){
 return QRect(qFloor(r.x()*dpr),qFloor(r.y()*dpr),qCeil(r.width()*dpr),qCeil(r.height()*dpr));
}
int main(int argc,char**argv){
 QApplication app(argc,argv);
 QListView view;QStandardItemModel model;
 auto*a=new QStandardItem(folderIcon(),QStringLiteral("Project documents"));
 auto*b=new QStandardItem(fileIcon(),QStringLiteral("Release notes.txt"));
 auto*c=new QStandardItem(fileIcon(),QStringLiteral("Sunset photograph.jpg"));
 model.appendRow(a);model.appendRow(b);model.appendRow(c);
 view.setModel(&model);view.setIconSize(QSize(48,48));
 const auto folder=MyfmDragAppearance::representative(view,model.index(0,0));
 const auto file=MyfmDragAppearance::representative(view,model.index(1,0));
 const auto photograph=MyfmDragAppearance::representative(view,model.index(2,0),photo());
 CHECK(!folder.icon.isNull()&&!file.icon.isNull()&&folder.name==QStringLiteral("Project documents"));
 CHECK(file.name==QStringLiteral("Release notes.txt")&&photograph.name==QStringLiteral("Sunset photograph.jpg"));
 CHECK(!photograph.thumbnail.isNull()&&photograph.thumbnail.size()==QSize(96,54));
 CHECK(MyfmDragAppearance::singleLineName(QStringLiteral("one\ntwo\tthree"))==QStringLiteral("one two three"));
 CHECK(MyfmDragAppearance::singleLineName(QString(1000,QChar('x'))+QStringLiteral(".txt")).size()<=512);
 CHECK(MyfmDragAppearance::singleLineName(QString(1000,QChar('x'))+QStringLiteral(".txt")).endsWith(QStringLiteral(".txt")));
 CHECK(MyfmDragAppearance::badgeText(1).isEmpty());CHECK(MyfmDragAppearance::badgeText(12)==QStringLiteral("12"));
 CHECK(MyfmDragAppearance::badgeText(999)==QStringLiteral("999"));CHECK(MyfmDragAppearance::badgeText(1000)==QStringLiteral("999+"));
 // Optional fixture-owned visual contact sheet, not a desktop screenshot.
 QImage sheet(660,340,QImage::Format_ARGB32_Premultiplied);sheet.fill(Qt::transparent);QPainter contact(&sheet);
 for(const bool dark:{false,true}){
  const auto palette=paletteFor(dark);
  for(const qreal dpr:{qreal(1),qreal(1.5),qreal(2)}){
   const auto one=MyfmDragAppearance::render(folder,palette,view.font(),48,dpr,1);
   const auto document=MyfmDragAppearance::render(file,palette,view.font(),48,dpr,1);
   const auto many=MyfmDragAppearance::render(folder,palette,view.font(),48,dpr,12);
   const auto image=MyfmDragAppearance::render(photograph,palette,view.font(),48,dpr,1);
   const auto large=MyfmDragAppearance::render(folder,palette,view.font(),48,dpr,10000);
   const auto rtl=MyfmDragAppearance::render(folder,palette,view.font(),48,dpr,12,Qt::RightToLeft);
   for(const auto*v:{&one,&document,&many,&image,&large,&rtl}){
    const auto logical=v->pixmap.deviceIndependentSize();
    CHECK(logical.width()>=108&&logical.width()<=318&&logical.height()>=67&&logical.height()<=84);
    CHECK(logical.width()>logical.height()+25);
    CHECK(v->pixmap.devicePixelRatio()==dpr&&v->hotspot==QPoint(4,4));
    const auto frame=v->pixmap.toImage();
    CHECK(frame.pixelColor(0,0).alpha()==0&&frame.pixelColor(int(4*dpr),int(4*dpr)).alpha()==0);
    CHECK(frame.pixelColor(frame.width()-1,frame.height()-1).alpha()==0);
   }
   const auto oneImage=one.pixmap.toImage(),manyImage=many.pixmap.toImage(),rtlImage=rtl.pixmap.toImage();
   const QRect previewRegion=scaled(QRect(19,19,53,53),dpr);
   CHECK(colorPixels(oneImage,QColor("#e4be63"),previewRegion)>100*dpr*dpr);
   CHECK(colorPixels(document.pixmap.toImage(),QColor("#edf1f8"),previewRegion)>100*dpr*dpr);
   // Real cached landscape (rather than its generic file decoration) is
   // aspect-fit: both sky and ground remain visible in the preview.
   CHECK(colorPixels(image.pixmap.toImage(),QColor("#467dba"),previewRegion)>100*dpr*dpr);
   CHECK(colorPixels(image.pixmap.toImage(),QColor("#b18c4d"),previewRegion)>100*dpr*dpr);
   CHECK(colorPixels(image.pixmap.toImage(),QColor("#edf1f8"),previewRegion)==0);
   const int cardRight=qFloor(one.pixmap.deviceIndependentSize().width())-4;
   const QRect nameArea=scaled(QRect(79,20,cardRight-86,50),dpr);
   // Actual rendered foreground glyph pixels in label; no label merely
   // inferred from model text or metadata. Check both palette polarities.
   CHECK(colorPixels(oneImage,palette.color(QPalette::WindowText),nameArea,18)>15*dpr*dpr);
   CHECK(colorPixels(oneImage,palette.color(QPalette::Highlight),oneImage.rect())==0);
   const int accent=colorPixels(manyImage,palette.color(QPalette::Highlight),manyImage.rect());
   CHECK(accent>80*dpr*dpr&&accent<manyImage.width()*manyImage.height()/8);
   CHECK(many.pixmap.width()>one.pixmap.width()&&rtl.pixmap.size()==many.pixmap.size());
   CHECK(colorPixels(rtlImage,QColor("#e4be63"),scaled(QRect(qFloor(rtl.pixmap.deviceIndependentSize().width())-75,19,53,53),dpr))>100*dpr*dpr);
   CHECK(colorPixels(rtlImage,palette.color(QPalette::Highlight),scaled(QRect(15,15,80,60),dpr))>80*dpr*dpr);
   if(dpr==1){
    const int x=dark?330:0;contact.fillRect(QRect(x,0,330,340),dark?QColor("#151a20"):QColor("#e5e8ec"));
    contact.drawPixmap(x+3,0,one.pixmap);contact.drawPixmap(x+3,84,document.pixmap);
    contact.drawPixmap(x+3,168,image.pixmap);contact.drawPixmap(x+3,252,many.pixmap);
   }
  }
 }
 contact.end();
 const auto bounded=MyfmDragAppearance::render({QIcon(),QString(10000,QChar('x')),QPixmap()},paletteFor(true),view.font(),4096,20,100000);
 CHECK(bounded.pixmap.devicePixelRatio()==4&&bounded.pixmap.width()<=1272&&bounded.pixmap.height()<=336);
 const auto fallback=bounded.pixmap.toImage();
 CHECK(fallback.pixelColor(0,0).alpha()==0&&colorPixels(fallback,paletteFor(true).color(QPalette::Text),scaled(QRect(19,19,53,53),4),20)>10);
 // Actual QDrag wiring (offscreen, no native exec). Keep the expected
 // independent URI/marker data unchanged while assigning presentation.
 QDrag drag(&view);auto*mime=new QMimeData;mime->setData("application/x-synthetic",QByteArray("fixture"));drag.setMimeData(mime);
 MyfmDragAppearance::apply(drag,view,photograph,2);
 CHECK(!drag.pixmap().isNull()&&drag.hotSpot()==QPoint(4,4));
 CHECK(drag.mimeData()->data("application/x-synthetic")==QByteArray("fixture"));
 if(argc==2){
  const QFileInfo target(QString::fromLocal8Bit(argv[1]));
  CHECK(!target.exists()&&!target.isSymLink()&&target.absoluteDir().exists()&&sheet.save(target.absoluteFilePath(),"PNG"));
 }
 std::puts("MYFM_DRAG_APPEARANCE_ROLE_DPR_BOUNDED_BADGE_PASS");
 std::puts("MYFM_DRAG_CARD_LABEL_PALETTE_THUMBNAIL_STACK_PASS");
}
