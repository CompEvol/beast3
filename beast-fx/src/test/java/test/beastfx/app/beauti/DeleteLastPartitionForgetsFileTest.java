package test.beastfx.app.beauti;


import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.testfx.api.FxRobot;
import org.testfx.framework.junit5.ApplicationExtension;
import org.testfx.framework.junit5.Start;
import org.testfx.util.WaitForAsyncUtils;

import beastfx.app.beauti.BeautiTabPane;
import beastfx.app.inputeditor.BeautiDoc.DOC_STATUS;
import javafx.stage.Stage;


/**
 * After the last partition is deleted the document is empty, so BEAUti must forget the file it
 * was loaded from or saved to. Otherwise File/Save, after new data is imported, silently
 * overwrites the old analysis (issue #384).
 */
@ExtendWith(ApplicationExtension.class)
public class DeleteLastPartitionForgetsFileTest extends BeautiBase {

	Stage stage;

	@Start
	public void start(Stage stage) {
		System.setProperty("beast.is.junit.testing", "true");
		try {
			BeautiTabPane tabPane = BeautiTabPane.main2(new String[] {}, stage);
			this.doc = tabPane.doc;
			this.stage = stage;
			stage.show();
		} catch (Exception e) {
			e.printStackTrace();
		}
	}


	@Test
	public void deletingLastPartitionForgetsFileName(FxRobot robot) throws Exception {
		importAlignment(NEXUS_DIR, new File("26.nex"), new File("47.nex"));
		WaitForAsyncUtils.waitForFxEvents();

		// as if the analysis had been saved, or loaded, as a.xml
		String fileName = new File("a.xml").getAbsolutePath();
		doc.setFileName(fileName);

		// deleting one of two partitions leaves an analysis: the file name stays
		selectPartitions(robot, 1);
		clickOnButtonWithText(robot, "-");
		WaitForAsyncUtils.waitForFxEvents();
		assertThat(doc.partitionNames).hasSize(1);
		assertThat(doc.getFileName()).as("file name after deleting one of two partitions").isEqualTo(fileName);

		// deleting the last partition empties the document: the file name is forgotten,
		// so the next Save asks for a file name, and the title no longer shows the old one
		selectPartitions(robot, 0);
		clickOnButtonWithText(robot, "-");
		WaitForAsyncUtils.waitForFxEvents();
		assertThat(doc.partitionNames).isEmpty();
		assertThat(doc.getFileName()).as("file name after deleting the last partition").isEmpty();
		assertThat(stage.getTitle()).as("window title").doesNotContain("a.xml");

		// import different data: the file name stays empty, and the new analysis is unsaved,
		// so File/Save goes to Save As instead of overwriting a.xml
		importAlignment(NEXUS_DIR, new File("59.nex"));
		WaitForAsyncUtils.waitForFxEvents();
		assertThat(doc.partitionNames).hasSize(1);
		assertThat(doc.getFileName()).as("file name after importing new data").isEmpty();
		assertThat(doc.validateModel()).as("document status after importing new data").isEqualTo(DOC_STATUS.DIRTY);
	}
}
