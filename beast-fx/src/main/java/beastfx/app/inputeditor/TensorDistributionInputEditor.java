package beastfx.app.inputeditor;


import beast.base.core.BEASTInterface;
import beast.base.core.Input;
import beast.base.inference.Distribution;
import beast.base.parser.PartitionContext;
import beast.base.spec.domain.Bool;
import beast.base.spec.inference.distribution.ScalarDistribution;
import beast.base.spec.inference.distribution.TensorDistribution;
import beast.base.spec.inference.parameter.*;
import beast.base.spec.type.*;
import beastfx.app.util.FXUtils;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class TensorDistributionInputEditor extends BEASTObjectInputEditor implements HasExpandBox {

	public TensorDistributionInputEditor() {
		super();
	}
    public TensorDistributionInputEditor(BeautiDoc doc) {
		super(doc);
	}

    //boolean useDefaultBehavior;
	boolean mayBeUnstable;

    @Override
    public Class<?> type() {
        //return ParametricDistributionInputEditor.class;
        return TensorDistribution.class;
    }

    
    static List<BeautiSubTemplate> tensorTemplates;
    static List<TensorDistribution<?,?>> templateInstances;
    static List<Class<?>> templateDomains;
    
    @Override
    public void init(Input<?> input, BEASTInterface beastObject, int itemNr, ExpandOption isExpandOption, boolean addButtons) {
        // useDefaultBehavior = !((beastObject instanceof beast.base.inference.distribution.Prior) || beastObject instanceof MRCAPrior || beastObject instanceof TreeDistribution);

    	if (tensorTemplates == null) {
    		Input<TensorDistribution<?,?>> _input = new Input<>("param", "dummy input");
        	_input.setType(TensorDistribution.class);
        	tensorTemplates = doc.getInputEditorFactory().getAvailableTemplates(_input, beastObject, null, doc);

        	templateInstances = new ArrayList<>();
        	templateDomains = new ArrayList<>();
            List<?> list = (List<?>) input.get();
            PartitionContext context = doc.getContextFor((BEASTInterface) list.get(itemNr));
            TensorDistribution<?,?> prior1 = (TensorDistribution <?,?>) list.get(itemNr);
        	for (BeautiSubTemplate template : tensorTemplates) {
        		TensorDistribution<?,?> newDist = (TensorDistribution<?,?>) template.createSubNet(context, prior1, _input, true);
            	templateInstances.add(newDist);
            	templateDomains.add(getDomain(newDist));
        	}
    	}
    	
    	
        //useDefaultBehavior = true;

        m_bAddButtons = addButtons;
        m_input = input;
        m_beastObject = beastObject;
		this.itemNr = itemNr;
        if (input.get() != null) {
            super.init(input, beastObject, itemNr, ExpandOption.FALSE, addButtons);
        } else {
        	pane = new HBox();
        }
        distrComboBox = createComboBox();
        if (distrComboBox != null) {
        	pane.getChildren().add(distrComboBox);
        } else {
        	// no distribution to choose from for this prior: show what it is and what it is
        	// built from, so that this is visible without expanding the row
        	innerDistrLabel = PriorEditorUtil.createPriorLabel(m_beastObject);
        	pane.getChildren().add(innerDistrLabel);
        }
        FXUtils.createHMCButton(pane, m_beastObject, m_input);
        PriorEditorUtil.spaceRow(pane);
        
        
        
        
        TensorDistribution<?,?> prior = (TensorDistribution<?,?>) beastObject;
        if (prior.paramInput.get() instanceof RealVector p) {
            // add range button for real parameters
            Button rangeButton = new Button(paramToString(p));
            initialValueButton = rangeButton;
            rangeButton.setOnAction(e -> {
                Button rangeButton1 = (Button) e.getSource();

                List<?> list = (List<?>) m_input.get();
                TensorDistribution<?,?> prior1 = (TensorDistribution<?,?>) list.get(itemNr);
                BEASTInterface p1 = (BEASTInterface) prior1.paramInput.get();
                BEASTObjectDialog dlg = new BEASTObjectDialog(p1, p1.getClass(), doc);
                if (dlg.showDialog()) {
                    dlg.accept(p1, doc);
                    ((BEASTInterface)p1).initAndValidate();
                    rangeButton1.setText(paramToString((RealVector<?>)p1));
                    refreshPanel();
                }
            });
            rangeButton.setMinWidth(InputEditor.Base.LABEL_SIZE.getWidth());
            rangeButton.setTooltip(new Tooltip("Initial value of " + ((BEASTInterface)p).getID()));
            
            pane.getChildren().add(rangeButton);
        } else if (prior.paramInput.get() instanceof IntVector p) {
            // add range button for integer parameters
            Button rangeButton = new Button(paramToString(p));
            initialValueButton = rangeButton;
            rangeButton.setOnAction(e -> {
                Button rangeButton1 = (Button) e.getSource();

                List<?> list = (List<?>) m_input.get();
                TensorDistribution<?,?> prior1 = (TensorDistribution<?,?>) list.get(itemNr);
                BEASTInterface p1 = (BEASTInterface) prior1.paramInput.get();
                BEASTObjectDialog dlg = new BEASTObjectDialog(p1, p1.getClass(), doc);
                if (dlg.showDialog()) {
                    dlg.accept(p1, doc);
                    p1.initAndValidate();
                    rangeButton1.setText(paramToString((IntVector<?>)p1));
                    refreshPanel();
                }
            });

            pane.getChildren().add(rangeButton);
        }
        
        
        
        
        
//        Pane pane1 = pane;
        registerAsListener(pane);        
//        pane = FXUtils.newHBox();
//        pane.getChildren().add(pane1);
//        getChildren().add(pane);

        // validateInput() may have run before the initial value button existed, so mark
        // the button now if the initial value is outside the prior's range
        checkInitialValue();
    } // init


	private Class<?> getDomain(TensorDistribution<?, ?> value) {
		if (value == null) {
			return null;
		}
		
    	if (value instanceof ScalarDistribution<?,?>) {
        	return null;
    	}

		return getParameterDomain(value.getInput("param").get());
//        Type superclass = value.getInput("param").get().getClass().getGenericSuperclass();
//        if (superclass instanceof ParameterizedType pt) {
//            Type [] types = pt.getActualTypeArguments();
//            while (types[0] instanceof ParameterizedType pt2) {
//            	types = pt2.getActualTypeArguments();
//            }
//        	Class<?> type = (Class<?>) types[0];
//        	return type;
//        }
//        
//        Log.warning("Cannot determine Domain of " + value.getClass().getName());
//        
//		return null;
	}
	
	
    /**
     * The per-element domain of a vector-valued {@code param} (e.g. {@code Real},
     * {@code PositiveReal}, {@code UnitInterval}), used by {@link #isCompatible} to
     * decide whether a prior template's declared domain covers it. This is only the
     * numeric range each element must fall in -- it says nothing about structural
     * constraints across elements (e.g. a Simplex's "elements sum to 1"), which
     * {@link #hasSimplexParam} checks separately and independently.
     * <p>
     * This editor is the fallback used for any {@link TensorDistribution} row whose
     * concrete class has no dedicated editor of its own -- currently Dirichlet, and any
     * future spec vector distribution added without one. IID has its own dedicated
     * {@link IIDInputEditor}, which carries an identical copy of this method for IID rows
     * specifically.
     *
     * @param param the vector-valued input to a {@link TensorDistribution}, e.g. a
     *              {@code RealVectorParam} or {@code IntVectorParam}
     * @return the {@link beast.base.spec.domain.Domain} subclass constraining param's
     *         elements, or {@code Scalar.class} if param isn't a recognised vector type
     */
    private Class<?> getParameterDomain(Object param) {
    	// a real-valued state-node vector (RealVectorParam, SimplexParam, ...) carries its
    	// own declared domain (e.g. Real, PositiveReal, UnitInterval) as an input
    	if (param instanceof RealVectorParam rvp) {
    		return rvp.domainTypeInput.get().getClass();
    	}
    	// same, for an int-valued state-node vector (IntVectorParam, IntSimplexParam, ...)
    	if (param instanceof IntVectorParam ivp) {
    		return ivp.domainTypeInput.get().getClass();
    	}
    	// not a state-node param but still implements RealVector (e.g. a plain value, not
    	// backed by an Input) -- fall back to reading the domain off the type itself
    	if (param instanceof RealVector rs) {
    		return rs.getDomain().getClass();
    	}
    	// same fallback for a non-param IntVector
    	if (param instanceof IntVector is) {
    		return is.getDomain().getClass();
    	}
    	// boolean vectors have only one possible domain (true/false), so there is nothing
    	// to look up
    	if (param instanceof BoolVector) {
    		return Bool.class;
    	}
    	// param isn't any recognised vector type -- shouldn't happen for a vector-valued
    	// prior's "param" input, but don't guess a domain we can't back up
        return Scalar.class;
	}

	String paramToString(RealVector<?> p) {
        return PriorEditorUtil.initialValueText(p);
    }

    String paramToString(IntVector<?> p) {
        return PriorEditorUtil.initialValueText(p);
    }

    private void registerAsListener(Node node) {
		if (node instanceof InputEditor) {
			((InputEditor)node).addValidationListener(_this);
		}
		if (node instanceof Pane) {
			for (Node child : ((Pane)node).getChildren()) {
				registerAsListener(child);
			}
		}
	}
    
	@Override
    /** suppress label **/
    protected void addComboBox(Pane box, Input<?> input, BEASTInterface beastObject0) {
    }

    @Override
    /** suppress input label**/
    protected void addInputLabel() {
        String name = formatName(m_beastObject.getID());
        boolean b = m_bAddButtons;
        m_bAddButtons = true;
        addInputLabel(name, PriorEditorUtil.labelTipText(getDoc(), m_input, m_beastObject, name));
        if (m_input.get() instanceof List) {
            m_inputLabel.setPrefWidth(PRIOR_LABEL_WIDTH);
        }
        m_bAddButtons = b;
    }

    /**
     * maps most significant digit to nr of ticks on graph *
     */
    final static int[] NR_OF_TICKS = new int[]{5, 10, 8, 6, 8, 10, 6, 7, 8, 9, 10};

    

    

	protected ComboBox<BeautiSubTemplate> createComboBox() {
		ComboBox<BeautiSubTemplate> comboBox = new ComboBox<>();

        TensorDistribution<?,?> prior = (TensorDistribution<?,?>) m_beastObject;
        String text = ((BEASTInterface)prior.paramInput.get()).getID();

        int k = 0;
        TensorDistribution<?,?> distr = (TensorDistribution<?,?>) m_beastObject;
        Object param = distr.paramInput.get();
        Class<?> domain = getParameterDomain(param);
        List<BeautiSubTemplate> compatible = new ArrayList<>();
        List<Class<?>> compatibleDomains = new ArrayList<>();
        for (BeautiSubTemplate template : tensorTemplates) {
        	if (isCompatible(domain, templateDomains.get(k), hasSimplexParam(param, templateInstances.get(k)))) {
        		compatible.add(template);
        		compatibleDomains.add(templateDomains.get(k));
        	}
        	k++;
        }
        // of several templates for the same distribution, offer the one meant for this domain
        comboBox.getItems().addAll(PriorEditorUtil.closestDomainPerClass(domain, compatible, compatibleDomains));
        
        if (comboBox.getItems().size() == 0) {
        	return null;
        }
        // A prior that no registered template creates (e.g. one a package wires up in its own
        // template) could not be chosen again once replaced: offer no choice for it. All
        // registered templates count, not only those offered: the template of the prior may
        // not fit the domain, while another one does and can be switched to.
        if (PriorEditorUtil.templateOf(prior, tensorTemplates) == null) {
        	return null;
        }

        comboBox.setId(text+".distr");
        // the label is the template name followed by the current parameter values, whether or
        // not the panel is expanded (as for scalar priors); the same function is used when the
        // cell is refreshed in validateInput(), so both always agree
        comboBox.setButtonCell(new PriorEditorUtil.DistrButtonCell(item -> PriorEditorUtil.distrLabel(item.toString() + getParameters(), m_beastObject)));

        // among the offered templates only: several templates can create the same class
        BeautiSubTemplate current = PriorEditorUtil.templateOf(prior, comboBox.getItems());
        if (current != null) {
        	comboBox.setValue(current);
        }
        comboBox.setOnAction(e -> {
            @SuppressWarnings("unchecked")
			ComboBox<BeautiSubTemplate> comboBox1 = (ComboBox<BeautiSubTemplate>) e.getSource();

            List<Distribution> list = (List<Distribution>) m_input.get();

            BeautiSubTemplate template = (BeautiSubTemplate) comboBox1.getValue();
            PartitionContext context = doc.getContextFor((BEASTInterface) list.get(itemNr));
            try {
            	// shared with ScalarDistributionInputEditor; also detaches the old prior from the
            	// parameter, which this handler did not do before
            	PriorEditorUtil.replacePrior(doc, template, context, list, itemNr);
            } catch (Exception e1) {
                e1.printStackTrace();
            }

//            if (prior1.distInput.get() instanceof Dirichlet) {
//            	Input<Function> alphaInput = ((Dirichlet)prior1.distInput.get()).alphaInput;
//            	Function f = alphaInput.get();
//            	if (f instanceof RealParameter) {
//            		((RealParameter)f).setDimension(prior1.m_x.get().getDimension());
//            	}
//            }
            
            sync();
            refreshPanel();
        });
        
        String tipText = getDoc().tipTextMap.get(m_beastObject.getID());
        if (tipText != null) {
        	comboBox.setTooltip(new Tooltip(tipText));
        }
        
        
        return comboBox;

	}
	
    
	/**
	 * Domain range checks in isCompatible() can't see the "elements sum to 1" structural
	 * constraint of a Simplex, so a Simplex-only template must line up with a
	 * Simplex-valued param, and a non-Simplex template must not be offered for one.
	 */
	private boolean hasSimplexParam(Object param, TensorDistribution<?,?> templateInstance) {
		Object templateParam = templateInstance == null ? null : templateInstance.getInput("param").get();
		boolean paramIsSimplex = param instanceof Simplex;
		boolean templateIsSimplex = templateParam instanceof Simplex;
		return paramIsSimplex == templateIsSimplex;
	}

	/**
	 * Compatible when one domain's range of values fully covers the other's: the
	 * template's domain is broad enough for the param (e.g. IID's "Real" template
	 * offered for a PositiveReal-domain vector), or narrow enough to stay within it
	 * (e.g. a PositiveReal-only template offered for a NonNegativeReal param). Checked
	 * both ways since neither direction alone covers both cases. Unrelated families
	 * (Real vs. Int vs. Bool) satisfy neither direction and are correctly rejected.
	 */
	private boolean isCompatible(Class<?> paramDomain, Class<?> templateDomain, boolean hasSimplexParam) {
    	if (templateDomain == null) {
    		// the "no prior" and ScalarDistribution templates should be rejected
    		return false;
    	}
    	if (!hasSimplexParam) {
    		return false;
    	}

		return templateDomain.isAssignableFrom(paramDomain) || paramDomain.isAssignableFrom(templateDomain);
	}

    
	/** combo box for selecting the distribution being edited, shown with its parameters **/
	private ComboBox<BeautiSubTemplate> distrComboBox;

	/** the "initial = ..." button, null if the parameter is neither a real nor an integer vector **/
	private Button initialValueButton;

	/** shown in place of the dropdown when there is no distribution to choose from **/
	private Label innerDistrLabel;

	@Override
	public void validateInput() {
		// a value in the parameter panel changed, so the parameters shown in the
		// combo box label are out of date: re-render the cell
		PriorEditorUtil.refreshLabel(distrComboBox);
		if (innerDistrLabel != null) {
			innerDistrLabel.setText(PriorEditorUtil.priorText(m_beastObject));
		}
		// A new prior may not allow the current initial value. Report it like other
		// validation errors instead of leaving an invalid model silently.
		if (!checkInitialValue()) {
			repaint();
			return;
		}
		super.validateInput();
	}

	/** @return true if the initial value of the parameter is within the range allowed by the prior **/
	private boolean checkInitialValue() {
		if (!(m_beastObject instanceof TensorDistribution<?,?> prior)) {
			return true;
		}
		String tooltip = prior.paramInput.get() instanceof BEASTInterface p ? "Initial value of " + p.getID() : null;
		return PriorEditorUtil.checkInitialValue(this, prior, initialValueButton, tooltip);
	}


	private String getParameters() {
    	StringBuilder b = null;
    	TensorDistribution<?,?> distr = (TensorDistribution<?,?>) m_beastObject;
    	for (Input<?> input: distr.listInputs()) {
    		if (!input.getName().equals("param")) {
    		Object o = input.get();
	    		if (o != null && (o instanceof RealScalarParam<?> ||o instanceof IntScalarParam || o instanceof BoolScalarParam)) {
	    			BEASTInterface p = (BEASTInterface) o;
	    			if (b == null) {
	    				b = new StringBuilder();
	    				b.append(p.getInput("value").get().toString().trim());
	    			} else {
	    				b.append(',');
	    				b.append(p.getInput("value").get().toString().trim());
	    			}
	    		} else if (o != null && o instanceof RealVectorParam<?> || o instanceof IntVectorParam<?> || o instanceof BoolVectorParam) {
	    			// vector hyperparameters (e.g. alpha of Dirichlet)
					BEASTInterface p = (BEASTInterface) o;
					if (b == null) {
						b = new StringBuilder();
						b.append(p.getInput("value").get().toString().trim());
					} else {
						b.append(',');
						b.append(p.getInput("value").get().toString().trim());
					}
	    		} else if (o != null && o instanceof Double && !input.getName().equals("offset")) {
	    			Double p = (Double) o;
	    			if (b == null) {
	    				b = new StringBuilder();
	    				b.append(p);
	    			} else {
	    				b.append(',');
	    				b.append(p);
	    			}
	    		}
    		}
    	}
		if (b == null) {
			return "";
		}
		return "[" + b.toString().replaceAll("[\\]\\[]", "") + "]";
	}
    
    VBox expandBox = null;
    
	public void setExpandBox(VBox expandBox) {
		this.expandBox = expandBox;
		
		VBox vbox = FXUtils.newVBox();
		vbox.getChildren().addAll(expandBox.getChildren());
		HBox hbox = FXUtils.newHBox();
		hbox.getChildren().add(vbox);
//		hbox.getChildren().add(createGraph());
		
		expandBox.getChildren().clear();
		expandBox.getChildren().add(hbox);

		for (Node node : vbox.getChildren()) {
			if (node instanceof InputEditor ie) {
				ie.addValidationListener(this);
			}
		}
	}

	
}
