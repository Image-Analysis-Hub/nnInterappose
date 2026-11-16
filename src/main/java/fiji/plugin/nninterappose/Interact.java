/*-
 * #%L
 * Use nnInteractive in Fiji
 * %%
 * Copyright (C) 2026 DSCB
 * %%
 * Redistribution and use in source and binary forms, with or without modification,
 * are permitted provided that the following conditions are met:
 * 
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 * 
 * 3. Neither the name of the DSCB nor the names of its contributors
 *    may be used to endorse or promote products derived from this software without
 *    specific prior written permission.
 * 
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED.
 * IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT,
 * INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING,
 * BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
 * DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
 * LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE
 * OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED
 * OF THE POSSIBILITY OF SUCH DAMAGE.
 * #L%
 */

/*
 */
package fiji.plugin.nninterappose;

import java.awt.Color;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.ItemEvent;
import java.awt.event.ItemListener;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Vector;

import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.WindowConstants;

import org.apache.commons.io.IOUtils;
import org.apposed.appose.Appose;
import org.apposed.appose.BuildException;
import org.apposed.appose.Environment;
import org.apposed.appose.NDArray;
import org.apposed.appose.Service;
import org.apposed.appose.TaskException;
import org.apposed.appose.Service.Task;
import org.apposed.appose.Service.TaskStatus;

import ij.CompositeImage;
import ij.IJ;
import ij.ImageListener;
import ij.ImagePlus;
import ij.ImageStack;
import ij.WindowManager;
import ij.gui.ImageCanvas;
import ij.gui.ImageWindow;
import ij.gui.Line;
import ij.gui.Overlay;
import ij.gui.PolygonRoi;
import ij.gui.Roi;
import ij.gui.Toolbar;
import ij.measure.Calibration;
import ij.plugin.ChannelSplitter;
import ij.plugin.Duplicator;
import ij.plugin.Orthogonal_Views;
import ij.plugin.PlugIn;
import ij.plugin.RGBStackMerge;
import ij.plugin.Slicer;
import ij.plugin.frame.RoiManager;
import ij.process.ImageConverter;
import ij.process.LUT;
import net.imagej.ImgPlus;
import net.imglib2.appose.NDArrays;
import net.imglib2.appose.ShmImg;
import net.imglib2.img.ImagePlusAdapter;
import net.imglib2.img.Img;
import net.imglib2.img.ImgView;
import net.imglib2.img.display.imagej.ImageJFunctions;
import net.imglib2.loops.LoopBuilder;
import net.imglib2.type.NativeType;
import net.imglib2.type.numeric.RealType;
import net.imglib2.type.numeric.real.DoubleType;
import net.imglib2.view.Views;

public class Interact implements PlugIn
{
	private RoiManager rm = null;  // handle ROIs interaction: inputs and results
	private ImagePlus imp = null; // img on which we are working
	private ImagePlus xzimp = null; // XZ view of imp
	private ImagePlus yzimp = null; // YZ view of imp
	private boolean ortho_views = false; // activate/desactivate ortho views
	
	private TaskListener listener; // listener to message
	
	private CompositeImage merged = null; // Results image
	private int nlabels = 0; // current number of labels created
	private boolean all_for_one = true; // define one object by ROI or all for one
	private boolean keep_rois = false; // Keep rois in ROIManager after computation
	
	private Service nnservice = null; // running python service
	final String run_script = getScript( this.getClass().getResource("run_session.py" ) );
	private String cuda_env = "cu126"; // default cuda version
	private boolean debug_mode = false; // print more messages
	
	private int cx, cy, cz;          // shared cursor position (0-based)
	private boolean busy = false;    // re-entrancy guard
	private double zScaleXZ = 1, zScaleYZ = 1; // scaling for the orthogonal views
	private ImageListener imageListener;
	
	/**
	 * Create the parameter interface
	 */
	public void main_gui()
	{
		JFrame frame = new JFrame("nnInter-Appose");
		frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
		frame.setSize(800, 250);
		
		// Initialize the nnInteractive python task
		JButton btnInit = new JButton("Initialize nnInteractive");
		btnInit.addActionListener( e -> 
		{
			initialize_nn();
		});
		btnInit.setBackground( new Color(205, 229, 252) );
		
		
		// Stop the nnInteractive python task
		JButton btnStop = new JButton("QUIT");
		btnStop.addActionListener( e -> 
		{
			stopService();
			frame.dispose();
			closeOrthoViews();
			// Split imp image and get the labels only
			
			new ChannelSplitter();
			ImagePlus labels = new ImagePlus( "Labels", ChannelSplitter.getChannel(merged, 2) );
			labels.show();
			merged.close();
			
		});
		
		// Debug mode on/off
		JCheckBox checkDebug = new JCheckBox( "Show debug messages" );
        checkDebug.setToolTipText( "Print debug messages in the console." );
        checkDebug.setSelected(false);
        checkDebug.addItemListener(new ItemListener() 
        {
        	  @Override
              public void itemStateChanged(ItemEvent e) 
              {
                  if (e.getStateChange() == ItemEvent.SELECTED) 
                  {
                	  debug_mode = true;
                  }
                  else if (e.getStateChange() == ItemEvent.DESELECTED)
                  {
                	  debug_mode = false;
                  }
              }
        });
        
		
		JLabel section_python = new JLabel( "nnInteractive setup" );
		section_python.setForeground(new Color(180,180,180));
		section_python.setFont(section_python.getFont().deriveFont(14f));
		
		JLabel sections = new JLabel("---------------------------------------------");
		sections.setForeground(new Color(200,200,200));
		sections.setFont(sections.getFont().deriveFont(12f));
		
		JLabel drawmsg = new JLabel( "<html>Draw ROI on the image or XZ or YZ views <br>"
				+ " Press <kbd>1</kbd> to add positive ROI <br>"
				+ " Press <kbd>2</kbd> to add negative ROI <br>"
				+ "<kbd>Ctrl+Left click</kbd> on segmented object to remove it </html>" );
		
		// Choose mode: one ROI to create one object or multiple ROIs to refine one object
		JComboBox<String> mode_choice = new JComboBox<String>();
        mode_choice.addItem("All ROIs define one object");
        mode_choice.addItem("One ROI by object");
        
        mode_choice.addItemListener(new ItemListener() 
        {
            @Override
            public void itemStateChanged(ItemEvent e) 
            {
                if (e.getStateChange() == ItemEvent.SELECTED) 
                {
                    String selected = (String) e.getItem();
                   //System.out.println("Changed to: " + selected);
                    if (selected.equals("One ROI by object"))
                    {
                    	all_for_one = false;
                    	//btnAddNeg.setEnabled(false);
                    }
                    else 
                    {
                    	all_for_one = true;
                    	//btnAddNeg.setEnabled(true);
                    }
                }
            }
        });
        mode_choice.setToolTipText( "Choose which mode of segmentation to use: each ROI defines a new object or all ROIs define more precisely one object" );
        mode_choice.setBackground( new Color(205, 229, 252) );
        
        JCheckBox checkRemoveRoi = new JCheckBox( "Remove ROIs after segmentation" );
        checkRemoveRoi.setToolTipText( "Remove the added ROIs from the ROIManager after computation. Uncheck this to keep the ROIs to rerun again" );
        checkRemoveRoi.setSelected(true);
        checkRemoveRoi.addItemListener(new ItemListener() 
        {
        	  @Override
              public void itemStateChanged(ItemEvent e) 
              {
                  if (e.getStateChange() == ItemEvent.SELECTED) 
                  {
                	  keep_rois = false;
                  }
                  else if (e.getStateChange() == ItemEvent.DESELECTED)
                  {
                	  keep_rois = true;
                  }
              }
        });
        
        // Open/close the orthogonal views
        JCheckBox checkOrthoViews = new JCheckBox( "Show orthogonal views" );
        checkOrthoViews.setToolTipText( "Add XZ and YZ views of the stack to allow annotations in these views too." );
        checkOrthoViews.setSelected(false);
        checkOrthoViews.addItemListener(new ItemListener() 
        {
        	  @Override
              public void itemStateChanged(ItemEvent e) 
              {
                  if (e.getStateChange() == ItemEvent.SELECTED) 
                  {
                	  openOrthoViews();
                  }
                  else if (e.getStateChange() == ItemEvent.DESELECTED)
                  {
                	 closeOrthoViews();
                  }
              }
        });
        
          
        // send roi to nn
		JButton btnSendRoi = new JButton("Segment from ROIs (or press '0')");
		btnSendRoi.addActionListener( e -> 
		{
			sendRois();
		});
		
		JLabel removeLab = new JLabel( "Ctrl+Left click on a segmented object to remove it" );
		removeLab.setToolTipText( "To remove a wrong segmentation, control+left click on the object" );
		
		// Choose cuda: for pytorch compatibility, which cuda to download
		JLabel cudaLab = new JLabel( "Cuda version:" );
		JComboBox<String> cuda_choice = new JComboBox<String>();
		cuda_choice.addItem("cu126");
		cuda_choice.addItem("cu130");
		cuda_choice.addItem("cpu");
        cuda_choice.addItemListener(new ItemListener() 
        {
            @Override
            public void itemStateChanged(ItemEvent e) 
            {
                if (e.getStateChange() == ItemEvent.SELECTED) 
                {
                    cuda_env = (String) e.getItem();
                }
            }
        });
        cuda_choice.setToolTipText( "Choose which version of CUDA is compatible with your GPU card" );
        		
		frame.setLayout( new GridBagLayout() );
		GridBagConstraints gbc = new GridBagConstraints();
		gbc.ipadx = 15;
		gbc.ipady = 15;
		gbc.insets = new Insets( 2, 2, 2, 2 ); // space between components
		
		int row = 0;
		gbc.gridy = row;
		gbc.gridx = 0;
		frame.add(section_python, gbc);
		
		gbc.gridx = 1;
		frame.add(checkDebug, gbc);
		
		row = row + 1;
		// Choose cuda and initialize
		JPanel cudas = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
		cudas.add(cudaLab);
		cudas.add(cuda_choice);

		gbc.gridy = row;
		gbc.gridx = 0;
		frame.add(cudas, gbc);
		
		gbc.gridy = row;
		gbc.gridx = 1;
		gbc.gridwidth = 1;
		frame.add(btnInit, gbc);
		
		row = row + 1;
		gbc.gridwidth = 2;
		gbc.gridx = 0;
		gbc.gridy = row;
		frame.add(sections, gbc);
		
		row = row + 1;
		// Drawing options
		gbc.gridx = 0;
		gbc.gridy = row;
		gbc.gridwidth = 2;
		gbc.gridheight = 3;
		frame.add( drawmsg, gbc );
		
		row = row + 3;
		gbc.gridy = row;
		gbc.gridx = 0;
		gbc.gridheight = 1;
		gbc.gridwidth = 1;
		frame.add(  checkOrthoViews, gbc );
		
		row = row + 2;
		gbc.gridx = 0;
		gbc.gridy = row;
		frame.add( mode_choice, gbc );
		gbc.gridx = 1;
		frame.add( checkRemoveRoi, gbc);
		
		row = row + 1;
		gbc.gridy = row;
		gbc.gridx = 0;
		frame.add( btnSendRoi,gbc );
		//row = row + 1;
		gbc.gridx = 1;
		gbc.gridy = row;
		gbc.gridwidth = 1;
		frame.add( btnStop, gbc );
	
		//frame.add( Box.createGlue(), gbc);
		//gbc.gridx = 2;
		//frame.add( Box.createGlue(), gbc);
		
		frame.setLocationRelativeTo(null);
		frame.pack();
		frame.setVisible(true);
	}
	
	public void addShortcuts( ImagePlus ip, String dir )
	{
		ImageWindow w = ip.getWindow();
		 
		if (w!=null)
		{
			// Mouse shortcuts: under a click
			MouseListener ml = new MouseListener() 
			{
				
				@Override
				public void mouseReleased(MouseEvent e) {}
				
				@Override
				public void mousePressed(MouseEvent e) {}
				
				@Override
				public void mouseExited(MouseEvent e) {}
				
				@Override
				public void mouseEntered(MouseEvent e) {}
				
				@Override
				public void mouseClicked(MouseEvent e) 
				{
					// Control + left click
					if ( e.getButton() == e.BUTTON1 )
					{
						if ( e.getModifiersEx() == e.CTRL_DOWN_MASK )
						{
							int label = getValueUnderClick( e );
							removeLabel( label );
							System.out.println("Removed object "+label);
						}
					}
				//System.out.println(e.getButton());
				//System.out.println(e.getModifiersEx());
				
				//System.out.println(e.);
					
				}
			};
			
			// Keyboard shortcuts
			KeyListener kl =  new KeyListener()
			{
						
				@Override
				public void keyReleased( KeyEvent e )
				{
					switch (e.getKeyChar() )
					{
					case '0':
						sendRois();
						break;
					case '1':
						//System.out.println("1 pressed");
						addRoi(true, dir);
						break;
					case '2':
						//System.out.println("2 pressed");
						addRoi(false, dir );
						break;
					default:
						break;
					}
				}

				@Override
				public void keyTyped(KeyEvent e) {	
				}

				@Override
				public void keyPressed(KeyEvent e) {	
				}
				
				
			};
			w.addKeyListener( kl );
			w.getCanvas().addKeyListener( kl );
			w.addMouseListener( ml );
			w.getCanvas().addMouseListener(ml);
		}
	}
	
	public int getValueUnderClick( MouseEvent e )
	{
		ImageCanvas canvas = merged.getCanvas();
        int x = canvas.offScreenX(e.getX());
        int y = canvas.offScreenY(e.getY());
		int index = merged.getStackIndex( 2, merged.getSlice(), 1);
		int label = (int) merged.getStack().getProcessor(index).getValue(x, y);
		return label;	
	}
	
	/**
	 * Add a ROI to the ROI Manager, naming it positive or negative for nninteractions
	 * param positive
	 */
	public void addRoi( boolean positive, String dir )
	{
		Roi roi = null;
		int slice = 0;
	
		switch( dir )
		{
		case "xy":
			roi = merged.getRoi();
			slice = merged.getSlice();
			break;
		case "xz":
			roi = xzimp.getRoi();
			slice = xzimp.getSlice();
			break;
		case "yz":
			roi = yzimp.getRoi();
			slice = yzimp.getSlice();
			break;
		default:
			break;
		}
		
		if ( roi == null )
		{
			IJ.log( "No active ROI to add to Manager" );
			return;
		}
		
		roi.setPosition( 1, slice, 1 );
		
		if ( positive )
			roi.setName("positive"+"_"+dir);
		else
			roi.setName("negative"+"_"+dir);
		rm.addRoi(roi);
	}
	
	/**
	 * Stop the currently active nnInteractive task: send it stop signal
	 */
	public void stopService()
	{
		if ( nnservice != null )
		{
			IJ.log( "Close python" );
			nnservice.close();
		}
	}
	
	/** Open orthogonal views */
	public void openOrthoViews()
	{
		ortho_views = true;
		
		// duplicate because reslice take it over
		//Duplicator dup = new Duplicator();
		//ImagePlus dimp = dup.run(imp);
		merged.show();
		merged.resetRoi();
		IJ.run(merged, "Reslice [/]...", "output=0.500 start=Left rotate avoid");

		yzimp = IJ.getImage();
		yzimp.setTitle("YZ View");
	    yzimp.resetDisplayRange();
	    yzimp.show();
	
	    // reslice in the other direction: reslice always do in XZ direction, no choice
		//Slicer slicer = new Slicer();
	    //xzimp = slicer.reslice(merged);
		IJ.run(merged, "Reslice [/]...", "output=0.500 start=Top avoid");
		xzimp = IJ.getImage(); 
		xzimp.setTitle("XZ View");
		xzimp.resetDisplayRange();
		xzimp.show();
		
		// Activates the shortcuts and the two views
		addShortcuts( xzimp, "xz");
		addShortcuts( yzimp, "yz"); 
				
		// Set position of cursor
		cx = imp.getWidth()/2;
		cy = imp.getHeight()/2;
		cz = imp.getZ() - 1;
		
		 // z stretch factors derived from actual sizes
	    zScaleXZ = xzimp.getHeight() / (double) imp.getNSlices();
	    zScaleYZ = yzimp.getWidth() / (double) imp.getNSlices();
	    //System.out.println("Scale "+zScaleYZ);

		addSyncListeners();
		setPosition(cx, cy, cz);
	}
	
	/** Check if one of the 3 image is active, the cursor is changing position or the slice is changed */
	private void addSyncListeners()
	{
	    // ---- Clicks / drags in the windows ----
	    attachMouse(merged.getCanvas(), 0);
	    attachMouse(xzimp.getCanvas(), 1);
	    attachMouse(yzimp.getCanvas(), 2);

	    // ---- Slice changes (scrollbar, keys, mouse wheel) ----
	    imageListener = new ImageListener() 
	    {
	        public void imageOpened(ImagePlus i) {}
	        public void imageClosed(ImagePlus i) 
	        {
	            if (i == merged || i == xzimp || i == yzimp) closeOrthoViews();
	        }
	        public void imageUpdated(ImagePlus i) 
	        {
	            if (busy) return;
	            if (i == merged)        setPosition(cx, cy, merged.getZ() - 1);
	            else if (i == xzimp) setPosition(cx, xzimp.getZ() - 1, cz);
	            else if (i == yzimp) setPosition(yzimp.getZ() - 1, cy, cz);
	        }
	    };
	    ImagePlus.addImageListener(imageListener);
	}

	/** Get the position of the mouse cursor for each of the 3 image */
	private void attachMouse(final ImageCanvas canvas, final int view)
	{
	    MouseAdapter ma = new MouseAdapter()
	    {
	        public void mousePressed(MouseEvent e)  { handle(e); }
	        public void mouseDragged(MouseEvent e)  { handle(e); }

	        private void handle(MouseEvent e) 
	        {
	            /**if (IJ.spaceBarDown() || Toolbar.getToolId() != Toolbar.RECTANGLE
	                    && Toolbar.getToolId() != Toolbar.CROSSHAIR
	                    && Toolbar.getToolId() != Toolbar.HAND) { return; }*/
	            
	            int px = canvas.offScreenX( e.getX() );
	            int py = canvas.offScreenY( e.getY() );
	            switch (view) 
	            {
	                case 0: setPosition(px, py, cz); break;                            
	                case 1: setPosition(px, cy, (int)(py / zScaleXZ)); break;            
	                case 2: setPosition(cx, py, (int)(px / zScaleYZ)); break;
	            }
	        }
	    };
	    canvas.addMouseListener(ma);
	    canvas.addMouseMotionListener(ma);
	}

	/** Move the shared cursor and refresh all 3 windows. */
	private void setPosition(int x, int y, int z)
	{
	    if (busy) return;
	    busy = true;
	    try {
	        cx = Math.max(0, Math.min(merged.getWidth()  - 1, x));
	        cy = Math.max(0, Math.min(merged.getHeight() - 1, y));
	        cz = Math.max(0, Math.min(merged.getNSlices() - 1, z));

	        if (merged.getZ()  != cz + 1) merged.setZ(cz + 1);
	        if (xzimp.getZ() != cy + 1) xzimp.setZ(cy + 1);
	        if (yzimp.getZ() != cx + 1) yzimp.setZ(cx + 1);

	        updateCrosshairs();
	    } finally {
	        busy = false;
	    }
	}

	/** Draw the lines in all 3 windows */
	private void updateCrosshairs()
	{
	    // XY: vertical line at x, horizontal line at y
	    Overlay o1 = new Overlay();
	    o1.add(line(cx + 0.5, 0, cx + 0.5, merged.getHeight(), Color.YELLOW));
	    o1.add(line(0, cy + 0.5, merged.getWidth(), cy + 0.5, Color.YELLOW));
	    merged.setOverlay(o1);

	    // XZ: vertical at x, horizontal at z*scale 
	    double zz = (cz + 0.5) * zScaleXZ;
	    Overlay o2 = new Overlay();
	    o2.add(line(cx + 0.5, 0, cx + 0.5, xzimp.getHeight(), Color.YELLOW));
	    o2.add(line(0, zz, xzimp.getWidth(), zz, Color.YELLOW));
	    xzimp.setOverlay(o2);

	    // YZ: vertical at z*scale, horizontal at y
	    double zy = (cz + 0.5) * zScaleYZ;
	    Overlay o3 = new Overlay();
	    o3.add(line(zy, 0, zy, yzimp.getHeight(), Color.YELLOW));
	    o3.add(line(0, cy + 0.5, yzimp.getWidth(), cy + 0.5, Color.YELLOW));
	    yzimp.setOverlay(o3);
	}

	private Line line(double x1, double y1, double x2, double y2, Color c)
	{
	    Line l = new Line(x1, y1, x2, y2);
	    l.setStrokeColor(c);
	    return l;
	}
	
	/** Close orthogonal views if they are opened */
	public void closeOrthoViews()
	{
	    ImagePlus.removeImageListener(imageListener);

		if ( ortho_views )
		{
			xzimp.close();
			yzimp.close();
		}
	    imp.setOverlay(null);

		ortho_views = false;
	}
	
	/**
	 * Remove the given label: replace by 0
	 * param label
	 */
	public void removeLabel( int label )
	{
		// Set the labels channel as active channel
		merged.setC( 2 );
		IJ.run(merged, "Macro...", "code=v=v-v*(v=="+label+") stack");
		//imp.updateAndDraw();
	}
	
	/**
	 * Get ROIs from ROiManager and send them to the python process to nnInteractive
	 */
	public < T extends RealType< T > & NativeType< T > >  void sendRois()
	{
		if ( nnservice == null )
		{
			IJ.log("No currently active session. nnInteractive will be initialized now, wait for it to finish...");
			initialize_nn();
			IJ.log("Environment and nnInteractive ready. Now doing the requested segmentation...");
		}
		
		// Check if has been initialised else do it now
		if ( merged == null )
			prepareResultImage();

		Roi[] rois = null;
		if ( keep_rois ) rois = rm.getRoisAsArray();
		
		
		// If in mode all_for_one, all ROIs will be deleted, so do it only once. If in mode one by one, do each ROI
		while ( rm.getCount() > 0 )
		{

			try 
			{
				final Map< String, Object > nninputs = new HashMap<>();  // could keep in memory last set of ROIs so that can reset last segmentation
				final List<List<Integer>> bboxes = new ArrayList<>();   // Type of nnInteraction: bounnding box
				final List<List<Integer>> points = new ArrayList<>();   // Type of nnInteraction: seeds point
				final List<List<List<Integer>>> scribbles = new ArrayList<>();  // Type of nnInteraction: scribbles
				final List<List<Integer>> scrib_prop = new ArrayList<>(); // Thickness of the scribbles drawings, and positive or negative interaction
				
				
				boolean first = true;
				// Get all possible ROIs
				while ( (all_for_one && (rm.getCount() > 0)) || (!all_for_one && first) )
				{
					Roi roi = rm.getRoi(0);
					// Handle different ROI possibilities
					int type = roi.getType();
					int z = roi.getZPosition() - 1; // getZPosition doesn't work for points ROI. -1 for starting at 0
					String[] roi_name = roi.getName().split( "_" );
					//System.out.println(roi_name[1]);
					int positive = roi_name[0].equals("negative")?0:1; // Roi is a positive seed 
					int switch_dir= roi_name[1].equals("xy")?0:roi_name[1].equals("xz")?1:2;
					switch (type) 
					{
					case Roi.RECTANGLE: 
						//System.out.println("Rectangle ROI");
						Rectangle rect = roi.getBounds();
						if ( switch_dir == 0)
							bboxes.add( Arrays.asList( z, z+1, rect.y, rect.y+rect.height, rect.x, rect.x+rect.width, positive) );
						if ( switch_dir == 1)
							bboxes.add( Arrays.asList( rect.y, rect.y+rect.height, z, z+1, rect.x, rect.x+rect.width, positive) );
						if ( switch_dir == 2)
							bboxes.add( Arrays.asList( rect.x, rect.x+rect.width, rect.y, rect.y+rect.height, z, z+1, positive) );
						break;  
					case Roi.OVAL:    
						IJ.log("Oval ROIs not handled");
						break; 
					case Roi.POLYGON:    
						IJ.log("Polygon ROis not handled yet. Fill an issue: https://github.com/Image-Analysis-Hub/nnInterappose/issues/new to ask for it to be added in priority");
						break;  
					case Roi.FREEROI:    
						IJ.log("Free ROIs not handled yet. Fill an issue: https://github.com/Image-Analysis-Hub/nnInterappose/issues/new to ask for it to be added in priority");
						break;
					case Roi.TRACED_ROI: break;
					case Roi.LINE:    
					case Roi.POLYLINE:  
					case Roi.FREELINE:   
						Point[] line_pts = roi.getContainedPoints();		
						int thickness = (int) roi.getStrokeWidth();
						List<List<Integer>> new_scribble = new ArrayList<>();
						for ( int j=0; j<line_pts.length; j++ )
						{
							if (switch_dir == 0)
								new_scribble.add( Arrays.asList( z, line_pts[j].y, line_pts[j].x ) );
							if (switch_dir == 1)
								new_scribble.add( Arrays.asList( line_pts[j].y, z, line_pts[j].x ) );
							if (switch_dir == 2)
								new_scribble.add( Arrays.asList( line_pts[j].x, line_pts[j].y, z ) );
						}
						scribbles.add( new_scribble );
						scrib_prop.add( Arrays.asList(thickness, positive) );
						break;  
					case Roi.ANGLE:      
						IJ.log("Angle ROIs are not handled");
						break;
					case Roi.COMPOSITE: 
						IJ.log("ROI type is not handled");
						break;
					case Roi.POINT: 
						Point[] pts = roi.getContainedPoints();
						for ( int j=0; j<pts.length; j++ )
						{
							if ( switch_dir == 0)
								points.add( Arrays.asList( z, pts[j].y, pts[j].x, positive) );
							if ( switch_dir == 1)
								points.add( Arrays.asList( pts[j].y, z, pts[j].x, positive) );
							if ( switch_dir == 2)
								points.add( Arrays.asList( pts[j].x, pts[j].y, z, positive) );
						
						}
						break;  // 10
					default:
						IJ.log("Unrecognized ROI");
						break;
					}
					rm.delete(0);
					first = false;
				}
				
				// Put in inputs to send to appose shared memory
				nninputs.put( "bboxs", bboxes );
				nninputs.put( "points", points );
				nninputs.put( "scribbles", scribbles );
				nninputs.put( "scribbles_properties", scrib_prop );

				// Go launch task of segmentation with the ROIs as seeds
				Task task = nnservice.task( run_script, nninputs );
				task.listen(listener.taskListener());
				task.waitFor();
				if ( task.status != TaskStatus.COMPLETE )
					throw new RuntimeException( "Python script failed with error: " + task.error );
				addOutputToLabels( task );	
			}
			catch ( Exception e)
			{
				IJ.error( "Something went wrong: " + e );
			}
		}
		// Put back the ROIs in the Manager if option to remove is off
		if ( keep_rois )
		{
			for ( Roi roi: rois )
				rm.addRoi(roi);
		}
		
		// Update ortho views if it's on
		if (ortho_views)
		{
			closeOrthoViews();
			openOrthoViews();
		}
	}
	
	/**
	 * Creates the image where the results will be displayed in.
	 * Makes a Composite with the raw image
	 */
	public void prepareResultImage()
	{
		int nslices = imp.getNSlices();
		// switch axes in the Composite image, so that it is 3D
		if ( nslices<= 1)
		{
			nslices = imp.getNFrames();
		}
	
		ImagePlus labels = IJ.createImage(
			    "Labels",               // title
			    "32-bit black",         // type + fill
			    imp.getWidth(),        // width
			    imp.getHeight(),       // height
			    1,
			    nslices,      // number of slices
			    1
		);
		useGlasbeyDarkLUT( labels );
		
		// Convert raw input image to 32-bits so that it can be overlaid
		ImageConverter ic = new ImageConverter(imp);
		ic.convertToGray32();
		ImagePlus[] channels = new ImagePlus[7]; // all possible channels
		if ( imp.getNChannels() > 1 )
		{
			int chan = imp.getC();
			channels[0] = new ImagePlus("Channel", new ChannelSplitter().getChannel( imp, chan ) );
		}
		else
		{
			channels[0] = imp;
		}
		channels[0].setDimensions(1, nslices, 1); // ensure it's the correct dimensions
		channels[1] = labels;

		// Merge create composite
		merged = (CompositeImage) RGBStackMerge.mergeChannels(channels, true);
		merged.show();
		merged.getProcessor().resetMinAndMax();
		
		transferCalibration( imp, merged );
		
		
	}
	
	
	/**
	 * Get the outputs in the shared memory and add it to the labels image
	 * param task
	 */
	public < T extends RealType< T > & NativeType< T > > void addOutputToLabels( Task task )
	{
		boolean as_contour = false; // first version with contour -> Rois
		if ( as_contour )
		{
			task.outputs.get("coordinates");
			Map<String, Object> rois = (Map<String, Object>) task.outputs.get( "coordinates" );
			boolean zaxis = imp.getNSlices() > 1; // work in Z axis, else in T axis
			for ( Map.Entry<String, Object> slice_roi: rois.entrySet() )
			{
				List<List<Double>> contour = (List<List<Double>>) slice_roi.getValue();
				System.out.println("Key: " + slice_roi.getKey() + ", Value: " + contour.get(0));
				Roi result = contourToRoi( contour );
				int slice = Integer.parseInt( slice_roi.getKey() ); 
				if ( zaxis )
				{
					result.setPosition( 1, slice+1, 1 ); // Starts at 1	
				}
				else
				{
					result.setPosition( 1, 1, slice+1 ); // Starts at 1				
				}
				result.setImage( imp ); 
				rm.addRoi( result );
				imp.setRoi( result );
			}
		}
		// versions with binary -> labels
		else
		{
			final NDArray maskArr = ( NDArray ) task.outputs.get( "binary_stack" );
			Img< T > output = new ShmImg<>( maskArr );
			nlabels ++;
			//System.out.println("Nlabels: "+nlabels);
			LoopBuilder.setImages(output)
		    .forEachPixel(p -> p.setReal(p.getRealDouble() * nlabels));
			output =  ImgView.wrap( Views.dropSingletonDimensions(output) );
			//System.out.println(output.numDimensions());
			ImagePlus labels = new ImagePlus("Labels", new ChannelSplitter().getChannel(merged, 2 ));
			Img<T> imgLabels = ImageJFunctions.wrap( labels );
	
			LoopBuilder.setImages( output, imgLabels )
			    .forEachPixel((s, d) -> d.setReal(d.getRealDouble() + s.getRealDouble()));

			// Refresh display
			merged.setC(2);
			//merged.setStack( labels.getStack() ); // change everything, not just the current channel
			// Replace the processor for each slice
			int cur_slice = merged.getZ();
			for (int z = 1; z <= merged.getNSlices(); z++) 
			{
			    merged.setZ(z);
			    merged.setProcessor( labels.getStack().getProcessor(z) );
			}
			// Put back to current slice, and reset contrast
			merged.setZ(cur_slice);
			merged.setDisplayRange(0, nlabels+1);
			merged.updateAndDraw();
		}
	}
	
	public static final void useGlasbeyDarkLUT( final ImagePlus imp )
	{
		final LUT lut = loadLutFromResource( "/glasbey_on_dark.lut" );
		useLUT( imp, lut );
	}
	
	private static LUT loadLutFromResource( final String resourcePath )
	{
		try (InputStream is = Interact.class.getResourceAsStream( resourcePath );
				BufferedReader reader = new BufferedReader( new InputStreamReader( is ) ))
		{

			if ( is == null )
			{
				IJ.error( "LUT resource not found: " + resourcePath );
				return null;
			}

			final byte[] reds = new byte[ 256 ];
			final byte[] greens = new byte[ 256 ];
			final byte[] blues = new byte[ 256 ];
			String line;
			int index = 0;

			while ( ( line = reader.readLine() ) != null && index < 256 )
			{
				line = line.trim();
				if ( line.isEmpty() )
					continue; // Skip empty lines

				// Split by whitespace
				final String[] parts = line.split( "\\s+" );
				if ( parts.length >= 3 )
				{
					reds[ index ] = ( byte ) Integer.parseInt( parts[ 0 ] );
					greens[ index ] = ( byte ) Integer.parseInt( parts[ 1 ] );
					blues[ index ] = ( byte ) Integer.parseInt( parts[ 2 ] );
					index++;
				}
			}

			if ( index != 256 )
			{
				IJ.error( "Invalid LUT file: expected 256 entries, found " + index );
				return null;
			}

			return new LUT( reds, greens, blues );
		}
		catch ( final IOException e )
		{
			IJ.error( "Failed to load LUT: " + e.getMessage() );
			return null;
		}
	}

	public static final void useLUT( final ImagePlus imp, final LUT lut )
	{
		imp.setLut( lut );
		imp.updateAndDraw();
	}

	/**
	 * Transfers the calibration of an {@link ImagePlus} to another one,
	 * generated from a capture of the first one.
	 *
	 * @param from
	 *            the imp to copy from.
	 * @param to
	 *            the imp to copy to.
	 */
	public static final void transferCalibration( final ImagePlus from, final ImagePlus to )
	{
		final Calibration fc = from.getCalibration();
		final Calibration tc = to.getCalibration();

		tc.setUnit( fc.getUnit() );
		tc.setTimeUnit( fc.getTimeUnit() );
		tc.frameInterval = fc.frameInterval;

		tc.pixelWidth = fc.pixelWidth;
		tc.pixelHeight = fc.pixelHeight;
		tc.pixelDepth = fc.pixelDepth;
	}
	
	/**
	 * Convert the python coordinates ListList to a Polygon ROI
	 * param contour
	 * return
	 */
	public static PolygonRoi contourToRoi( List<List<Double>> contour ) 
	{
	    int n = contour.size();
	    // Get the points in two arrays to create the polygon
	    float[] xPoints = new float[n];
	    float[] yPoints = new float[n];
	    for (int i = 0; i < n; i++) 
	    {
	    	//System.out.println(contour.get(i));
	        xPoints[i] = ((Number) contour.get(i).get(1)).floatValue();
	        yPoints[i] = ((Number) contour.get(i).get(0)).floatValue();
	    }

	    // Use Roi.POLYGON for a closed contour
	    return new PolygonRoi( xPoints, yPoints, n, Roi.POLYGON );
	}
	
	
	/**
	 * A utility to wrap an ImagePlus into an ImgPlus, without too many
	 * warnings. 
	 */
	@SuppressWarnings( { "rawtypes", "unchecked" } )
	public static final < T > ImgPlus< T > rawWraps( final ImagePlus imp )
	{

		// If several channels, use only the current one
		if ( (imp.getNChannels() > 1)  )
		{
			int chan = imp.getC();
			ImagePlus rawip = new ImagePlus( "Raw", new ChannelSplitter().getChannel(imp, chan) );
			final ImgPlus< DoubleType > img = ImagePlusAdapter.wrapImgPlus( rawip );
			final ImgPlus raw = img;
			return raw;
		}
		// else, wrap it		
		final ImgPlus< DoubleType > img = ImagePlusAdapter.wrapImgPlus( imp );
		final ImgPlus raw = img;
		return raw;
	}
	
	public void initialize_nn()
	{
		IJ.showStatus("Initializing python environment and nnInteractive...");
		listener = new TaskListener();
		listener.setDebug(debug_mode);
		
		if (nnservice == null)	
		{
			// Install/initialize the python env with nnInteractive
			try {
				initialize(listener);
			}
			catch ( final Exception e )
			{
				IJ.handleException( e );
			}	
			
		}				
	}
			
	/**
	 * Prepare the python environment and initialize nnInteractive to the active image
	 */
	public < T extends RealType< T > & NativeType< T > > void initialize(TaskListener listener) throws IOException, BuildException, InterruptedException, TaskException
	{
	
		final ImgPlus<T> img = rawWraps( imp );
		final String script = getScript( this.getClass().getResource("init_session.py" ) );
		/*
		 * Transfer the movie to shared object
		 */
		final Map< String, Object > inputs = new HashMap<>();
		inputs.put( "image", NDArrays.asNDArray( img ) );
		
		//IJ.log( "Downloading/Installing the environment if necessary..." );
		String envName = cuda_env; // can be modified if need several types of environment
		// Python env. specifications.
		String nnEnv = pixiEnv();
		
		//listener.message("Installing environment with pixi if necessary");
		final Environment env = Appose // the builder
					.pixi()
					.content( nnEnv )
					.subscribeProgress( listener.progressListener() ) // report progress visually
					.subscribeOutput( listener.outputListener() ) // report output visually
					.subscribeError( listener.errorListener() ) // log problems
					.build();
		
		//listener.message("Initializing the python environment");
		if (debug_mode) System.out.println("DEBUG: Initializing the python environment "+envName);
			
		final Environment activated = env.activate(envName);
		nnservice = activated.python();
		
		// Import all that depends on numpy for Windows
		nnservice.init("import numpy as np\n"
					+ "import torch\n"
					+ "import os\n"
					+ "from huggingface_hub import snapshot_download\n"
					+ "from nnInteractive.inference.inference_session import nnInteractiveInferenceSession\n"
					+ "from skimage.measure import find_contours\n"
					+ "from skimage.morphology import dilation, disk");
			
		Task task = nnservice.task( script, inputs );
			
		// Start the script, and return to Java immediately.
		if (debug_mode) System.out.println( "DEBUG: Starting nnInteractive task..." );
		
		// Listen for events from Python
		task.listen(  listener.taskListener() );  		    
		task.start();
		task.waitFor();
		//IJ.showStatus( "Annotation" );
			
			// Verify that it worked.
			if ( task.status != TaskStatus.COMPLETE )
				throw new RuntimeException( "Python script failed with error: " + task.error );
			listener.message( "Initialization done." );	
	}
	
	/*
	 * The Python script.
	 * 
	 * This is the Python code that will be run by the service. It is loaded from an existing
	 * .py file, placed in the URL location */
	public static String getScript( URL python_script )
	{
		String script = "";
		try {
			final URL scriptFile = python_script;
			script = IOUtils.toString(scriptFile, StandardCharsets.UTF_8);
			
		} catch (final IOException e) {
			e.printStackTrace();
		}
		return script;
	}
	
	/**
	 * Returns the content of the pixi.toml file to build the environment return
	 * throws IOException
	 */
	public static String pixiEnv() throws IOException
	{
		final URL pixiFile = Interact.class.getResource( "pixi.toml" );
		final String env = IOUtils.toString( pixiFile, StandardCharsets.UTF_8 );
		return env;
	}
	
	/**
	 * Launch the interactive process
	 */
	
	@Override
	public void run( final String arg )
	{
		// get/initialize the ROIManager
		rm = RoiManager.getInstance();
		if ( rm == null )
			rm = new RoiManager();
		rm.reset();
		rm.setVisible( true );
		
		// Get the current active image
		imp = WindowManager.getCurrentImage();
		if ( imp == null )
		{
			IJ.error( "No opened image found. Open one before" );
			return;
		}
		
		if ( (imp.getNSlices() <= 1) && (imp.getNFrames() <= 1) )
		{
			IJ.error("nnInteractive only works with 3D stacks");
			return;
		}
		
		if ( (imp.getNSlices() > 1) && (imp.getNFrames() > 1) )
		{
			IJ.error("nnInteractive cannot process 3D+time stacks. Process it frame by frame");
			return;
		}

		// Prepare the image with the results as composite
		prepareResultImage();
		// add shortcuts on the image
		addShortcuts( merged, "xy" );
		// interface
		main_gui();
	}


}
