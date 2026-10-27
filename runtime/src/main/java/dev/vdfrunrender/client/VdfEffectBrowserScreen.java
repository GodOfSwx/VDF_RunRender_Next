package dev.vdfrunrender.client;

import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;
import java.util.List;
import java.util.Locale;

/** Right sidebar with small XYZ controls above the effect browser. */
public final class VdfEffectBrowserScreen extends Screen {
    private static final int ROW_HEIGHT=18;
    private static final String[] AXES={"X","Y","Z"};
    private static final int[] AXIS_COLORS={0xE89E99,0xA0D4AA,0x9BBFEC};
    private static final String[] AXIS_HELP={
            "X: trái (-), phải (+), theo hướng nhìn ngang hiện tại.",
            "Y: xuống (-), lên (+), tính từ ngang đầu người chơi.",
            "Z: phía sau (-), phía trước (+), theo hướng nhìn ngang hiện tại; không tự tăng độ cao."};
    private final VdfPlaybackBrowserController controller=VdfPlaybackBrowserController.INSTANCE;
    private final VdfPlaybackInteraction activation=new VdfPlaybackInteraction();
    private final AxisSlider[] sliders=new AxisSlider[3];
    private final double[] offsets=new double[3];
    private final String[] offsetLabels={"0.0","0.0","0.0"};
    private String repeatLabel,markerLabel,wireLabel,attachmentLabel,particleLabel,pointLabel,orientationLabel,trajectoryLabel;
    private List<ResourceLocation> labelIds;private int labelWidth;private long labelRevision=-1;
    private String[] rowLabels;private Component[] rowTooltips;
    private VdfPlaybackPanelLayout panel;
    private PlaybackEditBox search;
    private VdfPanelSurface surface;private boolean painting;
    private Button play,stop,repeat,marker,wireframe,reload,attachment,particles,point,orientation;
    private Button trajectory;
    private boolean reloading;
    private int listOffset;
    private String error="";
    public VdfEffectBrowserScreen() {
        super(Component.literal("RunRender"));
        if(controller.getMode()!=VdfPlaybackBrowserController.ContextMode.PLAYER_MODEL)controller.setPlayerModelOffset(0,0,0);
        var offset=controller.getOffset();
        offsets[0]=offset.right();offsets[1]=offset.up();offsets[2]=offset.forward();
        for(int i=0;i<3;i++)offsetLabels[i]=number(offsets[i]);
    }
    private static String number(double value){return String.format(Locale.ROOT,"%.1f",value);}
    private String trajectoryButtonText(){return controller.trajectoryMode()==VdfPlaybackBrowserController.TrajectoryMode.FLYBY_CROSS?"Góc bắn: Bay ngang (Flyby)":"Góc bắn: Bắn thẳng (Forward)";}
    @Override protected void init() {
        if(surface!=null)surface.close();surface=new VdfPanelSurface();
        panel=VdfPlaybackPanelLayout.fit(width,height);activation.reset();repeatLabel=markerLabel=wireLabel=attachmentLabel=particleLabel=pointLabel=orientationLabel=trajectoryLabel=null;
        int x=panel.controlsX(),w=panel.controlsWidth();
        for(int axis=0;axis<3;axis++) {
            sliders[axis]=new AxisSlider(x+14,panel.axisTop()+axis*panel.axisStride(),w-48,axis);
            addRenderableWidget(sliders[axis]);
        }
        int buttonWidth=(w-6)/3;
        play=button("Phát",x,panel.actionsY(),buttonWidth,()->playSelected(),"Phát/chạy lại VFX. Enter cũng phát; bảng vẫn mở.");
        stop=button("Dừng",x+buttonWidth+3,panel.actionsY(),buttonWidth,()->{controller.stopAll();error="";},"Dừng tất cả VDF đang chạy và tắt mọi vòng lặp.");
        repeat=button("Lặp",x+(buttonWidth+3)*2,panel.actionsY(),buttonWidth,()->{
            storeOffsets();controller.toggleRepeat(controller.getLastSelectedEffect());error=controller.getPlaybackError();
        },"Bật/tắt tự phát lại hiệu ứng đang chọn.");
        int bw4=(w-9)/4;
        button("XYZ=0",x,panel.secondActionsY(),bw4,()->{
            for(int axis=0;axis<3;axis++){offsets[axis]=0;sliders[axis].setBlocks(0);}
            storeOffsets();applyOffsets();
        },"Đưa XYZ về 0: chế độ cố định cách người 2 block; chế độ theo người nằm tại ngang đầu.");
        marker=button("Mốc:1",x+bw4+3,panel.secondActionsY(),bw4,()->{
            controller.setMarkerEnabled(!controller.isMarkerEnabled());
        },"Hiện mốc ba trục XYZ tại điểm đặt. Mốc bám người khi chọn Gắn:Người; không chạy theo chuyển động bên trong VFX.");
        wireframe=button("Lưới:1",x+(bw4+3)*2,panel.secondActionsY(),bw4,()->{
            int cur=dev.vdfrunrender.runtime.VdfMeshDebugOverlay.getGlobalMode();
            int next=(cur==dev.vdfrunrender.runtime.VdfMeshDebugOverlay.OFF)
                    ?dev.vdfrunrender.runtime.VdfMeshDebugOverlay.WIREFRAME
                    :dev.vdfrunrender.runtime.VdfMeshDebugOverlay.OFF;
            dev.vdfrunrender.runtime.VdfMeshDebugOverlay.setGlobalMode(next);
        },"Bật/tắt hiển thị khung dây hình học (wireframe) trên các đa giác VFX.");
        reload=button("Reload",x+(bw4+3)*3,panel.secondActionsY(),bw4,this::reloadResources,"Nạp lại tài nguyên và JSON VFX (F3+T). Nhấn Phát để chạy bản mới.");
        int half=(w-3)/2;
        attachment=button("Gắn:Cố định",x,panel.attachmentY(),half,()->{
            storeOffsets();if(!controller.toggleFollowing())error=controller.getPlaybackError();
        },"Cố định: giữ điểm đặt. Theo người: bám vị trí ở ngang đầu, XYZ=0 nằm trên người, không cộng 2 block. Chọn điểm và cách theo hướng ở hàng dưới.");
        particles=button("Hạt:Theo",x+half+3,panel.attachmentY(),w-half-3,()->{
            if(!controller.toggleParticleMode())error=controller.getPlaybackError();
        },"Theo: hạt đã sinh di chuyển cùng người. Lưu: hạt giữ hệ tọa độ tại lúc sinh và tiếp tục chuyển động ở đó. Đổi chế độ dựng lại lượt đang chọn.");
        point=button("Điểm:Thân",x,panel.handY(),half,()->{
            storeOffsets();if(!controller.cycleAttachmentPoint())error=controller.getPlaybackError();
        },"Chọn thân (mốc ngang đầu), tay phải hoặc tay trái theo model nhân vật. XYZ tính từ điểm đó. Dùng F5 để quan sát tay thật.");
        orientation=button("Hướng:Giữ",x+half+3,panel.handY(),w-half-3,()->{
            if(!controller.toggleOrientation())error=controller.getPlaybackError();
        },"Giữ: hướng và trục XYZ giữ lúc Phát. Nhìn: hướng và trục XYZ theo cả góc ngang/dọc của tầm nhìn. Điểm tay vẫn theo hoạt ảnh tay.");
        trajectory=button(trajectoryButtonText(),x,panel.aeroY(),w,()->{
            controller.toggleTrajectoryMode();
        },"Chuyển góc bắn cho đạn VFX:\n- Bay ngang (Flyby): đạn bay ngang tầm mắt cách 7 block để ngắm trọn vẹn profile nón Mach & bow shock.\n- Bắn thẳng (Forward): bắn thẳng từ tay về phía hồng tâm nhìn.");
        search=new PlaybackEditBox(font,panel.listX(),panel.searchY(),panel.listWidth(),18,Component.literal("Tìm VFX"));
        search.setHint(Component.literal("Tìm VFX…"));search.setValue(controller.getSearchText());
        search.setResponder(value->{controller.setSearchText(value);listOffset=0;activation.reset();error="";updateButtons();});
        addRenderableWidget(search);
        var ids=controller.listAvailableEffects();
        if(controller.getLastSelectedEffect()==null&&!ids.isEmpty())controller.setLastSelectedEffect(ids.getFirst());
        listOffset=VdfPlaybackInteraction.initialListOffset(ids,controller.getLastSelectedEffect(),panel.rows());
        updateButtons();setInitialFocus(search);
    }
    private Button button(String name,int x,int y,int w,Runnable action,String tooltip) {
        var button=new PlaybackButton(x,y,w,Component.literal(name),ignored->{activation.reset();action.run();updateButtons();});
        button.setTooltip(Tooltip.create(Component.literal(tooltip)));
        return addRenderableWidget(button);
    }
    private void storeOffsets(){if(surface!=null)surface.invalidate();controller.setPlayerModelOffset(offsets[0],offsets[1],offsets[2]);error="";}
    private void applyOffsets(){if(!controller.applyPlacementToSelected())error=controller.getPlaybackError();updateButtons();}
    private boolean playSelected(){storeOffsets();boolean started=controller.play(controller.getLastSelectedEffect());if(!started)error=controller.getPlaybackError();updateButtons();return started;}
    private void reloadResources() {
        if(reloading||minecraft==null)return;
        var client=minecraft;reloading=true;error="";
        updateButtons();if(surface!=null)surface.invalidate();
        try {
            client.reloadResourcePacks().whenCompleteAsync((unused,failure)->{
                reloading=false;
                if(failure!=null)error="Reload: "+failure;
                updateButtons();if(surface!=null)surface.invalidate();
            },client);
        } catch(RuntimeException failure) {
            reloading=false;error="Reload: "+failure;
            updateButtons();if(surface!=null)surface.invalidate();
        }
    }
    private void updateButtons() {
        ResourceLocation id=controller.getLastSelectedEffect();
        boolean available=id!=null&&VdfDefinitionRegistry.INSTANCE.get(id)!=null;
        if(play!=null)play.active=available&&!reloading;
        if(reload!=null)reload.active=!reloading;
        if(attachment!=null){String text=controller.isFollowing()?"Gắn:Người":"Gắn:Cố định";if(!text.equals(attachmentLabel)){attachmentLabel=text;attachment.setMessage(Component.literal(text));}attachment.active=!reloading;}
        if(particles!=null){String text=controller.particleMode()==dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET?"Hạt:Theo":"Hạt:Lưu";if(!text.equals(particleLabel)){particleLabel=text;particles.setMessage(Component.literal(text));}particles.active=controller.isFollowing()&&!reloading;}
        if(point!=null){String text=switch(controller.attachmentPoint()){case BODY->"Điểm:Thân";case RIGHT_HAND->"Điểm:Tay P";case LEFT_HAND->"Điểm:Tay T";};if(!text.equals(pointLabel)){pointLabel=text;point.setMessage(Component.literal(text));}point.active=controller.isFollowing()&&!reloading;}
        if(orientation!=null){String text=controller.orientation()==dev.vdfrunrender.api.AttachmentOrientation.KEEP_INITIAL?"Hướng:Giữ":"Hướng:Nhìn";if(!text.equals(orientationLabel)){orientationLabel=text;orientation.setMessage(Component.literal(text));}orientation.active=controller.isFollowing()&&!reloading;}
        if(trajectory!=null){
            String text=trajectoryButtonText();
            if(!text.equals(trajectoryLabel)){trajectoryLabel=text;trajectory.setMessage(Component.literal(text));}
            trajectory.active=!reloading;
        }
        // Stop-all stays available even with no selection or during a replay cooldown.
        if(repeat!=null){repeat.active=available&&!reloading;String text=repeat.getWidth()<55?(controller.isRepeat(id)?"Lặp:1":"Lặp:0"):(controller.isRepeat(id)?"Lặp:Bật":"Lặp:Tắt");if(!text.equals(repeatLabel)){repeatLabel=text;repeat.setMessage(Component.literal(text));}}
        if(marker!=null){String text=marker.getWidth()<55?(controller.isMarkerEnabled()?"Mốc:1":"Mốc:0"):(controller.isMarkerEnabled()?"Mốc:Bật":"Mốc:Tắt");if(!text.equals(markerLabel)){markerLabel=text;marker.setMessage(Component.literal(text));}}
        if(wireframe!=null){boolean on=dev.vdfrunrender.runtime.VdfMeshDebugOverlay.getGlobalMode()!=dev.vdfrunrender.runtime.VdfMeshDebugOverlay.OFF;String text=on?"Lưới:1":"Lưới:0";if(!text.equals(wireLabel)){wireLabel=text;wireframe.setMessage(Component.literal(text));}}
    }
    private List<ResourceLocation> effects(){var ids=controller.listAvailableEffects();listOffset=Math.clamp(listOffset,0,Math.max(0,ids.size()-panel.rows()));return ids;}
    private void cacheRows(List<ResourceLocation> ids){
        long revision=VdfDefinitionRegistry.INSTANCE.snapshot().revision();int width=panel.listWidth()-22;
        if(labelIds==ids&&labelWidth==width&&labelRevision==revision)return;
        labelIds=ids;labelWidth=width;labelRevision=revision;rowLabels=new String[ids.size()];rowTooltips=new Component[ids.size()];
        for(int i=0;i<ids.size();i++){var id=ids.get(i);rowLabels[i]=font.plainSubstrByWidth(id.getPath(),width);String problem=VdfDefinitionRegistry.INSTANCE.error(id);rowTooltips[i]=Component.literal(id+(problem==null?"\nNhấp đúp: phát/chạy lại, giữ bảng mở":"\n"+problem));}
    }
    private ResourceLocation effectAt(double mouseX,double mouseY,List<ResourceLocation> ids) {
        if(mouseX<panel.listX()||mouseX>=panel.listX()+panel.listWidth()||mouseY<panel.listTop())return null;
        int row=(int)((mouseY-panel.listTop())/ROW_HEIGHT);
        return row<panel.rows()&&row+listOffset<ids.size()?ids.get(row+listOffset):null;
    }
    private boolean adjusting(){for(var slider:sliders)if(slider!=null&&slider.pending)return true;return false;}
    @Override public void tick(){super.tick();updateButtons();}
    @Override public void renderBackground(GuiGraphics graphics,int mouseX,int mouseY,float partialTick){}
    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float partialTick) {
        var ids=effects();var hover=effectAt(mouseX,mouseY,ids);hoveredRow=hover==null?-1:ids.indexOf(hover);painting=false;super.render(graphics,mouseX,mouseY,partialTick);
        long key=surfaceKey(ids);
        surface.update(graphics,key,g->{painting=true;try{paintPanel(g,mouseX,mouseY,partialTick);}finally{painting=false;}});
        graphics.drawManaged(()->{
            if(controller.isMarkerEnabled())VdfPlaybackMarkerOverlay.render(graphics,true,adjusting(),panel.x()-8);
            surface.draw(graphics,panel.x(),panel.y(),panel.width(),panel.height(),width,height);
        });
        int x=panel.x(),y=panel.y(),innerX=panel.controlsX(),innerWidth=panel.controlsWidth();ResourceLocation selected=controller.getLastSelectedEffect();
        String registryError=selected==null?null:VdfDefinitionRegistry.INSTANCE.error(selected);
        String detail=reloading?"Đang nạp":!error.isEmpty()?error:registryError!=null?registryError:controller.isRunning(selected)?"Đang phát":controller.isRepeat(selected)?"Chờ lặp":"Sẵn sàng";
        ResourceLocation hovered=effectAt(mouseX,mouseY,ids);
        if(hovered!=null){int row=(int)((mouseY-panel.listTop())/ROW_HEIGHT)+listOffset;graphics.renderTooltip(font,rowTooltips[row],mouseX,mouseY);}
        else if(mouseX>=innerX&&mouseX<innerX+innerWidth&&mouseY>=y&&mouseY<y+39)
            graphics.renderTooltip(font,Component.literal(mouseY>=y+23&&selected!=null?selected.toString():detail),mouseX,mouseY);
    }
    private long surfaceKey(List<ResourceLocation> ids){
        long key=VdfDefinitionRegistry.INSTANCE.snapshot().revision();key=key*31+width;key=key*31+height;key=key*31+System.identityHashCode(ids);
        var selected=controller.getLastSelectedEffect();key=key*31+java.util.Objects.hashCode(selected);key=key*31+error.hashCode();key=key*31+(reloading?1:0);key=key*31+listOffset;
        for(double offset:offsets)key=key*31+Double.doubleToLongBits(offset);
        key=key*31+(controller.isRunning(selected)?1:0);key=key*31+(controller.isRepeat(selected)?1:0);key=key*31+(controller.isMarkerEnabled()?1:0);key=key*31+dev.vdfrunrender.runtime.VdfMeshDebugOverlay.getGlobalMode();
        key=key*31+(controller.isFollowing()?1:0);key=key*31+controller.particleMode().ordinal();key=key*31+controller.attachmentPoint().ordinal();key=key*31+controller.orientation().ordinal();key=key*31+controller.trajectoryMode().ordinal();
        for(int i=listOffset;i<Math.min(ids.size(),listOffset+panel.rows());i++)key=key*31+(controller.isRunning(ids.get(i))?1:0);
        for(var widget:renderables)if(widget instanceof net.minecraft.client.gui.components.AbstractWidget w){key=key*31+(w.isHoveredOrFocused()?1:0);key=key*31+(w.active?1:0);if(w instanceof Button&&font.width(w.getMessage())>w.getWidth()-4)key=key*31+Util.getMillis()/50;}
        key=key*31+search.getValue().hashCode();key=key*31+search.getCursorPosition();if(search.isFocused())key=key*31+(Util.getMillis()-search.focusEpoch)/300;
        return key*31+hoveredRow;
    }
    private int hoveredRow=-1;
    private void paintPanel(GuiGraphics graphics,int mouseX,int mouseY,float partialTick){
        int x=panel.x(),y=panel.y(),right=x+panel.width(),bottom=y+panel.height(),innerX=panel.controlsX(),innerWidth=panel.controlsWidth();
        var ids=effects();cacheRows(ids);ResourceLocation selected=controller.getLastSelectedEffect();
        String registryError=selected==null?null:VdfDefinitionRegistry.INSTANCE.error(selected);
        String detail=reloading?"Đang nạp":!error.isEmpty()?error:registryError!=null?registryError:controller.isRunning(selected)?"Đang phát":controller.isRepeat(selected)?"Chờ lặp":"Sẵn sàng";
        String state=reloading?detail:!error.isEmpty()||registryError!=null?"Lỗi":detail;
        // One managed batch for panel and widgets. Tooltips remain outside because they own their batch.
        graphics.drawManaged(() -> {
            graphics.fill(x,y,right,bottom,0xEE111B29);graphics.fill(x,y,right,y+21,0xEE223047);
            graphics.drawString(font,title,innerX,y+7,0xECF4FF,false);
            graphics.drawString(font,font.plainSubstrByWidth(state,Math.max(0,innerWidth-font.width("RunRender")-8)),
                    right-8-Math.min(font.width(state),Math.max(0,innerWidth-font.width("RunRender")-8)),y+7,
                    !error.isEmpty()||registryError!=null?0xFFB18D:controller.isRunning(selected)?0x97D8B1:0xADBFD4,false);
            graphics.drawString(font,font.plainSubstrByWidth(selected==null?"Chọn VFX phía dưới":selected.getPath(),innerWidth),innerX,y+28,0xEAF4FF,false);
            for(int axis=0;axis<3;axis++) {
                int rowY=panel.axisTop()+axis*panel.axisStride();String value=offsetLabels[axis];
                graphics.drawString(font,AXES[axis],innerX,rowY+4,AXIS_COLORS[axis],false);
                graphics.drawString(font,value,innerX+innerWidth-font.width(value),rowY+4,0xDDE8F5,false);
            }
            int rangeLeft=sliders[2].getX()+4,rangeRight=sliders[2].getX()+sliders[2].getWidth()-4;
            graphics.drawString(font,"-10",rangeLeft,panel.rangeY(),0x9AAFC8,false);
            graphics.drawString(font,"0",(rangeLeft+rangeRight-font.width("0"))/2,panel.rangeY(),0x9AAFC8,false);
            graphics.drawString(font,"+10",rangeRight-font.width("+10"),panel.rangeY(),0x9AAFC8,false);
            graphics.fill(innerX,panel.listHeadingY()-5,right-8,panel.listHeadingY()-4,0x704F6481);
            graphics.drawString(font,"VFX · "+ids.size(),panel.listX(),panel.listHeadingY(),0xBDCEE3,false);
            for(int row=0;row<panel.rows()&&row+listOffset<ids.size();row++) {
                var id=ids.get(row+listOffset);int top=panel.listTop()+row*ROW_HEIGHT;
                boolean chosen=id.equals(selected),hovered=mouseX>=panel.listX()&&mouseX<panel.listX()+panel.listWidth()&&mouseY>=top&&mouseY<top+ROW_HEIGHT;
                graphics.fill(panel.listX(),top,panel.listX()+panel.listWidth(),top+ROW_HEIGHT-1,hovered?0xE6334760:chosen?0xD22B435F:0x701B293B);
                if(chosen)graphics.fill(panel.listX(),top,panel.listX()+2,top+ROW_HEIGHT-1,0xFF8DCFFF);
                boolean invalid=VdfDefinitionRegistry.INSTANCE.error(id)!=null;
                graphics.fill(panel.listX()+6,top+7,panel.listX()+9,top+10,invalid?0xFFFFB18D:controller.isRunning(id)?0xFF97D8B1:0xFF7188A3);
            }
            // Submit all row backgrounds before text, rather than switching GUI/font buffers per row.
            for(int row=0;row<panel.rows()&&row+listOffset<ids.size();row++) {
                var id=ids.get(row+listOffset);int top=panel.listTop()+row*ROW_HEIGHT;
                boolean chosen=id.equals(selected),invalid=VdfDefinitionRegistry.INSTANCE.error(id)!=null;
                graphics.drawString(font,rowLabels[row+listOffset],panel.listX()+14,top+5,invalid?0xFFB18D:chosen?0xE0F1FF:0xB5C7DC,false);
            }
            if(ids.isEmpty())graphics.drawString(font,font.plainSubstrByWidth("Không tìm thấy VFX",panel.listWidth()),panel.listX(),panel.listTop()+5,0xADBFD4,false);
            if(ids.size()>panel.rows()){int track=panel.rows()*ROW_HEIGHT,thumb=Math.max(8,track*panel.rows()/ids.size()),top=panel.listTop()+(track-thumb)*listOffset/(ids.size()-panel.rows());graphics.fill(right-5,top,right-3,top+thumb,0xFF7694B5);}
            super.render(graphics,mouseX,mouseY,partialTick);
        });
    }
    @Override public void removed(){if(surface!=null)surface.close();super.removed();}
    @Override public boolean mouseClicked(double mouseX,double mouseY,int button) {
        surface.invalidate();
        if(VdfRunRenderClient.TEST_PANEL_KEY.matchesMouse(button)){onClose();return true;}
        if(super.mouseClicked(mouseX,mouseY,button)){activation.reset();return true;}
        ResourceLocation clicked=effectAt(mouseX,mouseY,effects());
        if(button==0&&clicked!=null){boolean activate=activation.click(clicked,mouseX,mouseY,Util.getMillis());controller.setLastSelectedEffect(clicked);error="";updateButtons();if(activate)playSelected();return true;}
        activation.reset();return false;
    }
    @Override public boolean mouseScrolled(double mouseX,double mouseY,double horizontal,double vertical) {
        surface.invalidate();activation.reset();
        if(mouseX>=panel.listX()&&mouseX<panel.listX()+panel.listWidth()&&mouseY>=panel.listTop()&&mouseY<panel.y()+panel.height()-8){listOffset-=(int)Math.signum(vertical)*3;effects();return true;}
        return super.mouseScrolled(mouseX,mouseY,horizontal,vertical);
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        surface.invalidate();activation.reset();
        if(key==GLFW.GLFW_KEY_F8||VdfRunRenderClient.TEST_PANEL_KEY.matches(key,scan)){onClose();return true;}
        if(key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER){playSelected();return true;}
        return super.keyPressed(key,scan,modifiers);
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){surface.invalidate();return super.mouseDragged(x,y,button,dx,dy);}
    @Override public boolean charTyped(char letter,int modifiers){surface.invalidate();return super.charTyped(letter,modifiers);}
    @Override public void onClose(){for(AxisSlider slider:sliders)if(slider!=null)slider.commitPending();activation.reset();super.onClose();}
    @Override public boolean isPauseScreen(){return false;}
    private final class AxisSlider extends AbstractSliderButton {
        private final int axis;private boolean pending;
        AxisSlider(int x,int y,int width,int axis){super(x,y,width,panel.axisHeight(),Component.empty(),VdfPlaybackInteraction.sliderPosition(offsets[axis]));this.axis=axis;updateMessage();setTooltip(Tooltip.create(Component.literal(AXIS_HELP[axis]+" Giới hạn ±10 block; bước 0.1.")));}
        void setBlocks(double blocks){offsetLabels[axis]=number(blocks);value=VdfPlaybackInteraction.sliderPosition(blocks);pending=false;updateMessage();}
        @Override protected void updateMessage(){setMessage(Component.literal(AXES[axis]+": "+offsetLabels[axis]+" block"));}
        @Override protected void applyValue(){offsets[axis]=VdfPlaybackInteraction.sliderBlocks(value);offsetLabels[axis]=number(offsets[axis]);value=VdfPlaybackInteraction.sliderPosition(offsets[axis]);pending=true;activation.reset();storeOffsets();}
        void commitPending(){if(pending){pending=false;applyOffsets();}}
        @Override public void onRelease(double x,double y){super.onRelease(x,y);commitPending();}
        @Override public boolean keyPressed(int key,int scan,int modifiers){if(key==GLFW.GLFW_KEY_LEFT||key==GLFW.GLFW_KEY_RIGHT){value=VdfPlaybackInteraction.sliderPosition(offsets[axis]+(key==GLFW.GLFW_KEY_LEFT?-0.1:0.1));applyValue();updateMessage();commitPending();return true;}return super.keyPressed(key,scan,modifiers);}
        @Override public void renderWidget(GuiGraphics graphics,int mouseX,int mouseY,float partialTick) {
            if(!painting)return;
            int left=getX()+4,right=getX()+getWidth()-4,mid=(left+right)/2,center=left+(int)Math.round(value*(right-left)),top=getY()+getHeight()/2-2;
            graphics.fill(left,top,right,top+4,0x90000000|AXIS_COLORS[axis]);graphics.fill(Math.min(mid,center),top,Math.max(mid,center),top+4,0xFF000000|AXIS_COLORS[axis]);
                graphics.fill(mid,top-2,mid+1,top+6,0xFF7D94AD);graphics.fill(center-3,getY()+1,center+4,getY()+getHeight()-1,isHoveredOrFocused()?0xFFF0F6FD:0xFF000000|AXIS_COLORS[axis]);
        }
    }
    private final class PlaybackButton extends Button {
        PlaybackButton(int x,int y,int w,Component label,OnPress onPress){super(x,y,w,16,label,onPress,DEFAULT_NARRATION);}
        @Override protected void renderWidget(GuiGraphics graphics,int mouseX,int mouseY,float partial){
            if(!painting)return;
            VdfGuiSpriteBatch.draw(graphics,SPRITES.get(active,isHoveredOrFocused()),getX(),getY(),getWidth(),getHeight(),alpha);
            renderString(graphics,net.minecraft.client.Minecraft.getInstance().font,getFGColor()|net.minecraft.util.Mth.ceil(alpha*255F)<<24);
        }
    }
    private final class PlaybackEditBox extends EditBox {
        private long focusEpoch=Util.getMillis();
        PlaybackEditBox(net.minecraft.client.gui.Font font,int x,int y,int w,int h,Component label){super(font,x,y,w,h,label);}
        @Override public void renderWidget(GuiGraphics graphics,int mouseX,int mouseY,float partial){if(painting)super.renderWidget(graphics,mouseX,mouseY,partial);}
        @Override public void setFocused(boolean focused){super.setFocused(focused);if(focused)focusEpoch=Util.getMillis();if(surface!=null)surface.invalidate();}
    }

}

