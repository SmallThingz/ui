#include "../drag_appearance.hpp"
#include <cstdio>
#include <cstdlib>
#define CHECK(x) do{if(!(x)){std::fprintf(stderr,"drag appearance line %d\n",__LINE__);std::abort();}}while(false)
int main(int argc,char**argv){
 QApplication app(argc,argv);
 QListView view;QStandardItemModel model;
 QPixmap red(32,32);red.fill(QColor(220,20,30));
 QPixmap green(32,32);green.fill(QColor(20,220,30));
 auto*a=new QStandardItem(QIcon(red),QStringLiteral("pressed"));
 auto*b=new QStandardItem(QIcon(green),QStringLiteral("other"));model.appendRow(a);model.appendRow(b);
 view.setModel(&model);view.setIconSize(QSize(48,48));
 const auto representative=MyfmDragAppearance::representative(view,model.index(0,0));
 CHECK(!representative.isNull());
 QPalette palette=view.palette();palette.setColor(QPalette::Highlight,QColor(15,80,210));palette.setColor(QPalette::HighlightedText,Qt::white);
 CHECK(MyfmDragAppearance::badgeText(1).isEmpty());CHECK(MyfmDragAppearance::badgeText(12)==QStringLiteral("12"));
 CHECK(MyfmDragAppearance::badgeText(999)==QStringLiteral("999"));CHECK(MyfmDragAppearance::badgeText(1000)==QStringLiteral("999+"));
 for(const qreal dpr:{qreal(1),qreal(1.5),qreal(2)}){
  const auto one=MyfmDragAppearance::render(representative,palette,view.font(),48,dpr,1);
  const auto many=MyfmDragAppearance::render(representative,palette,view.font(),48,dpr,12);
  const int width=int(std::ceil(56*dpr));CHECK(one.pixmap.size()==QSize(width,width));
  CHECK(one.pixmap.devicePixelRatio()==dpr&&many.pixmap.devicePixelRatio()==dpr);
  CHECK(one.hotspot==QPoint(4,4)&&many.hotspot==one.hotspot);
  const auto oneImage=one.pixmap.toImage(),manyImage=many.pixmap.toImage();
  CHECK(oneImage.pixelColor(0,0).alpha()==0&&manyImage.pixelColor(0,0).alpha()==0);
  // Actual source model's chosen red icon, not the other selected/green item.
  const auto center=oneImage.pixelColor(int(26*dpr),int(25*dpr));
  CHECK(center.alpha()==255&&center.red()>180&&center.green()<80);
  // The count badge changes exactly the lower-right rendered region; no
  // full-pane screenshot and no change to unrelated representative pixels.
  int changed=0,badge=0;
  for(int y=0;y<width;++y)for(int x=0;x<width;++x){
   const auto a=oneImage.pixelColor(x,y),b=manyImage.pixelColor(x,y);
   if(a!=b){++changed;CHECK(y>=int(38*dpr)-1);}
   if(b.alpha()==255&&b.blue()>150&&b.red()<50)++badge;
  }
  CHECK(changed>0&&badge>0);
 }
 const auto bounded=MyfmDragAppearance::render(QIcon(),palette,view.font(),4096,20,1);
 CHECK(bounded.pixmap.size()==QSize(288,288)&&bounded.pixmap.devicePixelRatio()==4);
 const auto fallback=bounded.pixmap.toImage();int opaque=0;
 for(int y=0;y<fallback.height();++y)for(int x=0;x<fallback.width();++x)opaque+=fallback.pixelColor(x,y).alpha()!=0;
 CHECK(opaque>0&&opaque<fallback.width()*fallback.height());
 // Actual QDrag property wiring (offscreen, no native exec here).
 QDrag drag(&view);auto*mime=new QMimeData;mime->setData("application/x-synthetic",QByteArray("fixture"));drag.setMimeData(mime);
 MyfmDragAppearance::apply(drag,view,representative,2);
 CHECK(!drag.pixmap().isNull()&&drag.hotSpot()==QPoint(4,4));
 CHECK(drag.mimeData()->data("application/x-synthetic")==QByteArray("fixture"));
 std::puts("MYFM_DRAG_APPEARANCE_ROLE_DPR_BOUNDED_BADGE_PASS");
}
