/*******************************************************************************
 * Copyright (c) 2026 Hannes Wellmann and others.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0, available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package org.eclipse.platform.jextract;

import org.codehaus.plexus.classworlds.realm.ClassRealm;
import org.codehaus.plexus.component.configurator.BasicComponentConfigurator;
import org.codehaus.plexus.component.configurator.ComponentConfigurationException;
import org.codehaus.plexus.component.configurator.ConfigurationListener;
import org.codehaus.plexus.component.configurator.expression.ExpressionEvaluator;
import org.codehaus.plexus.configuration.PlexusConfiguration;

/** Lets Maven bind inclusion tags to their nested classes. */
public class JextractConfigurator extends BasicComponentConfigurator {
	@Override
	public void configureComponent(Object component, PlexusConfiguration configuration,
			ExpressionEvaluator evaluator, ClassRealm realm, ConfigurationListener listener)
			throws ComponentConfigurationException {
		PlexusConfiguration elements = configuration.getChild("includedElements", false);
		if (elements != null) {
			for (PlexusConfiguration element : elements.getChildren()) {
				Class<? extends IncludedElement> type = switch (element.getName()) {
				case "function" -> IncludedElement.Function.class;
				case "constant" -> IncludedElement.Constant.class;
				case "struct" -> IncludedElement.Struct.class;
				case "union" -> IncludedElement.Union.class;
				case "variable" -> IncludedElement.Variable.class;
				case "typeDef", "type-def" -> IncludedElement.TypeDef.class;
				default -> throw new ComponentConfigurationException("Unknown included element: " + element.getName());
				};
				element.setAttribute("implementation", type.getName());
			}
		}
		super.configureComponent(component, configuration, evaluator, realm, listener);
	}
}
