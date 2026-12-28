// Synthetic real QMenu icon rendering; no desktop/theme/user content required.
#include <smallthingz/sharp_style.hpp>
#include "../native/applications/myfm/sharp_style.hpp"
#include <QCryptographicHash>

#define CHECK(x) do { if (!(x)) qFatal("%s:%d: %s", __FILE__, __LINE__, #x); } while (false)

static QPixmap artwork(QColor first,QColor second, bool alternate=false)
{
    QPixmap pix(16,16);
    pix.fill(Qt::transparent);
    QPainter painter(&pix);
    // Hard edges give stable, exact opaque samples at both device scales.
    painter.fillRect(QRect(4,4,4,8),first);
    painter.fillRect(QRect(8,4,4,8),second);
    if(alternate)painter.fillRect(QRect(3,12,10,2),first);
    return pix;
}

static QIcon icon(QColor first,QColor second)
{
    QIcon result(artwork(first,second));
    result.addPixmap(artwork(first,second,true),QIcon::Normal,QIcon::On);
    result.addPixmap(artwork(QColor(20,150,80),QColor(210,180,20)),QIcon::Disabled,QIcon::Off);
    result.addPixmap(artwork(QColor(20,150,80),QColor(210,180,20),true),QIcon::Disabled,QIcon::On);
    return result;
}

static QPalette palette(bool dark)
{
    QPalette p;
    for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
        p.setColor(group,QPalette::Window,dark?QColor(31,33,36):QColor(229,231,234));
        p.setColor(group,QPalette::Base,dark?QColor(22,23,25):QColor(248,249,250));
        p.setColor(group,QPalette::Button,dark?QColor(40,42,45):QColor(216,218,221));
        p.setColor(group,QPalette::Highlight,QColor(70,120,170));
        p.setColor(group,QPalette::WindowText,group==QPalette::Disabled?
                   (dark?QColor(130,133,138):QColor(112,115,118)):
                   (dark?QColor(241,242,243):QColor(24,25,26)));
    }
    return p;
}

static QImage iconRaster(QMenu &menu,QAction *action)
{
    // Both styles use matching pad, check and icon sizes, while their
    // distinct actual font/layout/background policy remains intact.
    const QRect row=menu.actionGeometry(action);
    CHECK(!row.isEmpty()&&menu.isVisible());
    const int check=action->isCheckable()?15:0;
    const auto area=QStyle::visualRect(menu.layoutDirection(),row,
        QRect(row.left()+7+check,row.center().y()-8,16,16));
    const auto grab=menu.grab();
    const auto dpr=grab.devicePixelRatioF();
    return grab.toImage().copy(qRound(area.x()*dpr),qRound(area.y()*dpr),
                              qRound(16*dpr),qRound(16*dpr)).convertToFormat(QImage::Format_ARGB32);
}

static QColor sample(const QImage &image, int x,int y)
{
    const qreal scale=image.width()/16.0;
    return image.pixelColor(qFloor((x+.5)*scale),qFloor((y+.5)*scale));
}

static void hashRaster(const QImage &image)
{
    const auto bytes=QByteArray(reinterpret_cast<const char*>(image.constBits()),image.sizeInBytes());
    qInfo("FM_IMAGE %s",qPrintable(QCryptographicHash::hash(bytes,QCryptographicHash::Sha256).toHex()));
}

int main(int argc,char **argv)
{
    QApplication app(argc,argv);
    const bool baseline=app.arguments().contains("--baseline");
    const auto black=icon(Qt::black,Qt::black);
    const auto white=icon(Qt::white,Qt::white);
    const auto colored=icon(QColor(180,30,40),QColor(20,80,200));
    const auto multi=icon(QColor(20,20,20),QColor(170,170,170));
    int commonFailures=0;
    for(bool fm:{false,true}){
        if(fm)app.setStyle(new ::SharpMenuStyle(QStyleFactory::create("Fusion")));
        else app.setStyle(new smallthingz::SharpMenuStyle(QStyleFactory::create("Fusion")));
        for(bool dark:{true,false}){
            app.setPalette(palette(dark));
            for(auto direction:{Qt::LeftToRight,Qt::RightToLeft}){
                for(bool enabled:{true,false}){
                    for(bool checked:{false,true}){
                        for(int kind=0;kind<4;++kind){
                            QMenu menu;
                            menu.setLayoutDirection(direction);
                            auto *action=menu.addAction(QVector<QIcon>{black,white,colored,multi}.at(kind),"Icon");
                            if(checked){action->setCheckable(true);action->setChecked(true);}
                            action->setEnabled(enabled);
                            menu.popup(QPoint(20,20));
                            QApplication::processEvents();
                            if(enabled)menu.setActiveAction(action);
                            QApplication::processEvents();
                            auto image=iconRaster(menu,action);
                            const QColor fg=menu.palette().color(enabled?menu.palette().currentColorGroup():
                                                                  QPalette::Disabled,QPalette::WindowText);
                            if(kind<2){
                                const bool matches=sample(image,5,6)==fg&&sample(image,10,6)==fg;
                                if(!fm&&!matches)++commonFailures;
                                if(fm||!baseline)CHECK(matches);
                                if(checked&&(fm||!baseline))CHECK(sample(image,7,12)==fg);
                            }else if(enabled){
                                CHECK(sample(image,5,6)==(kind==2?QColor(180,30,40):QColor(20,20,20)));
                                CHECK(sample(image,10,6)==(kind==2?QColor(20,80,200):QColor(170,170,170)));
                            }else{
                                CHECK(sample(image,5,6)==QColor(20,150,80));
                                CHECK(sample(image,10,6)==QColor(210,180,20));
                            }
                            if(fm)hashRaster(image);
                            // Repaint with the same key also exercises cache-hit parity.
                            CHECK(iconRaster(menu,action)==image);
                            menu.close();
                            QApplication::processEvents();
                        }
                    }
                }
            }
        }
    }
    CHECK(baseline?commonFailures>0:commonFailures==0);
    qInfo("MENU_ICON_RESULT commonFailures=%d totalNeutral=32 baseline=%d",commonFailures,baseline);
}
