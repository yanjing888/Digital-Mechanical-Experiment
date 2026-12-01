package cn.ncut.lab.service;

import cn.ncut.lab.config.WorkflowSchema;
import cn.ncut.lab.util.JsonUtil;
import cn.ncut.lab.web.ApiException;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import javax.sql.DataSource;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static cn.ncut.lab.service.RunService.*;

@SpringJUnitConfig(WorkflowTest.Config.class)
class WorkflowTest {
    static final java.time.Instant DEVICE_TIME=java.time.Instant.now().minusSeconds(60).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    static final String DEVICE_STAMP=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss").withZone(java.time.ZoneId.of("Asia/Shanghai")).format(DEVICE_TIME);
    @Configuration @EnableTransactionManagement
    static class Config {
        @Bean DataSource dataSource(){return new DriverManagerDataSource("jdbc:h2:mem:workflow;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");}
        @Bean JdbcTemplate db(DataSource d){return new JdbcTemplate(d);}
        @Bean DataSourceTransactionManager transactionManager(DataSource d){return new DataSourceTransactionManager(d);}
        @Bean WanceDataService wance() throws IOException {
            var dir=Files.createTempDirectory("workflow-wance-");
            var file=dir.resolve(DEVICE_STAMP+".mdb");
            dir.toFile().deleteOnExit();file.toFile().deleteOnExit();
            try(var database=com.healthmarketscience.jackcess.DatabaseBuilder.create(
                    com.healthmarketscience.jackcess.Database.FileFormat.V2000,file.toFile())) {
                var table=new com.healthmarketscience.jackcess.TableBuilder("OriginalData")
                        .addColumn(new com.healthmarketscience.jackcess.ColumnBuilder("ID",com.healthmarketscience.jackcess.DataType.LONG))
                        .addColumn(new com.healthmarketscience.jackcess.ColumnBuilder("TestNo",com.healthmarketscience.jackcess.DataType.LONG))
                        .addColumn(new com.healthmarketscience.jackcess.ColumnBuilder("PlayTime",com.healthmarketscience.jackcess.DataType.DOUBLE))
                        .addColumn(new com.healthmarketscience.jackcess.ColumnBuilder("LoadValue",com.healthmarketscience.jackcess.DataType.DOUBLE))
                        .addColumn(new com.healthmarketscience.jackcess.ColumnBuilder("PositionValue",com.healthmarketscience.jackcess.DataType.DOUBLE))
                        .toTable(database);
                table.addRow(1,1,0.0,0.0,0.0);
                table.addRow(2,1,1.0,2000.0,0.5);
                table.addRow(3,1,2.0,3000.0,1.0);
                var head=new com.healthmarketscience.jackcess.TableBuilder("ReportSecondHead")
                        .addColumn(new com.healthmarketscience.jackcess.ColumnBuilder("Name",com.healthmarketscience.jackcess.DataType.TEXT))
                        .addColumn(new com.healthmarketscience.jackcess.ColumnBuilder("Unit",com.healthmarketscience.jackcess.DataType.TEXT))
                        .addColumn(new com.healthmarketscience.jackcess.ColumnBuilder("Col",com.healthmarketscience.jackcess.DataType.LONG)).toTable(database);
                head.addRow("抗拉强度Rm","MPa",2);
                var body=new com.healthmarketscience.jackcess.TableBuilder("ReportSecondBody")
                        .addColumn(new com.healthmarketscience.jackcess.ColumnBuilder("Value",com.healthmarketscience.jackcess.DataType.TEXT))
                        .addColumn(new com.healthmarketscience.jackcess.ColumnBuilder("Col",com.healthmarketscience.jackcess.DataType.LONG)).toTable(database);
                body.addRow("37.5",2);
            }
            Files.setLastModifiedTime(file,java.nio.file.attribute.FileTime.from(java.time.Instant.now().minusSeconds(10)));
            return new WanceDataService(dir.toString(),"");
        }
        @Bean RunService runs(JdbcTemplate db,WanceDataService wance){return new RunService(db,wance);}
        @Bean ClassroomService classroom(RunService r){return new ClassroomService(r);}
        @Bean ReportDeskService desk(RunService r,TeachingService t){return new ReportDeskService(r,t);}
        @Bean ReportParser parser(){return new ReportParser();}
        @Bean TeachingService teaching(RunService r,ReportParser p){return new TeachingService(r,p);}
        @Bean ReviewService review(RunService r,TeachingService t){return new ReviewService(r,t,new DifyService(),new FractureService());}
    }
    @Autowired ClassroomService classroom;@Autowired ReportDeskService desk;@Autowired RunService runs;@Autowired TeachingService teaching;@Autowired ReviewService review;@Autowired JdbcTemplate db;@Autowired WanceDataService wance;
    final Actor teacher=new Actor(true,"教师"),student=new Actor(false,"s1"),mate=new Actor(false,"s2"),outsider=new Actor(false,"s3");
    String runId;
    @BeforeEach void setup() {
        db.execute("DROP ALL OBJECTS");WorkflowSchema.create(db);
        db.execute("CREATE TABLE tasks(id VARCHAR(64),exp_id VARCHAR(32),exp_name VARCHAR(64),time_text VARCHAR(128))");
        db.execute("CREATE TABLE students(sid VARCHAR(32),name VARCHAR(64),task_id VARCHAR(64),group_id VARCHAR(32),personal_json LONGTEXT,personal_submitted_at VARCHAR(64),personal_score DOUBLE,personal_comment LONGTEXT)");
        db.execute("CREATE TABLE task_groups(task_id VARCHAR(64),group_id VARCHAR(32))");
        db.execute("CREATE TABLE lab_groups(id VARCHAR(32),name VARCHAR(64))");
        db.execute("CREATE TABLE group_reports(task_id VARCHAR(64),group_id VARCHAR(32),data_json LONGTEXT,score DOUBLE,comment LONGTEXT,deductions_json LONGTEXT)");
        db.update("INSERT INTO tasks VALUES('task','TENS','材料拉伸',?)",DEVICE_TIME.minusSeconds(3600).toString());
        db.update("INSERT INTO lab_groups VALUES('g1','第一组'),('g2','第二组')");
        db.update("INSERT INTO task_groups VALUES('task','g1'),('task','g2')");
        db.update("INSERT INTO students(sid,name,task_id,group_id) VALUES('s1','学生甲','task','g1'),('s2','学生乙','task','g1'),('s3','学生丙','task','g2')");
        db.execute("ALTER TABLE students ADD cls VARCHAR(64) DEFAULT '土木一班'");
        db.execute("ALTER TABLE students ADD major VARCHAR(128)");
        runs.provision("task");runId=str(runs.runs(student).get(0).get("id"));
    }
    @Test void scheduledTasksAreViewableButCannotCollectUntilOwnerStartsAllGroups() throws Exception {
        db.execute("ALTER TABLE tasks ADD teacher VARCHAR(64)");
        db.update("INSERT INTO tasks(id,exp_id,exp_name,time_text,teacher) VALUES('future','TENS','材料拉伸','下周',?)",teacher.id());
        db.update("INSERT INTO task_groups VALUES('future','g1'),('future','g2')");
        db.update("UPDATE students SET task_id='future'");
        runs.scheduleTask("future",List.of("STEEL_TENS"));runs.provision("future");
        String future=RunService.runIdFor("future","g1");
        assertEquals("scheduled",runs.detail(future,student).get("lessonState"));
        assertEquals(false,runs.detail(future,student).get("classOpen"));
        assertEquals(409,assertThrows(ApiException.class,()->runs.photo(future,student,photo(),"正面")).getStatus());
        assertEquals(409,assertThrows(ApiException.class,()->runs.importData(future,student,csv(),2,1,0,"N")).getStatus());
        assertEquals(409,assertThrows(ApiException.class,()->classroom.confirm(future,student,Map.of("scoreVersion",0))).getStatus());
        assertEquals(403,assertThrows(ApiException.class,()->runs.startTask("future",student)).getStatus());
        assertEquals(403,assertThrows(ApiException.class,()->runs.startTask("future",new Actor(true,"其他教师"))).getStatus());
        runs.startTask("future",teacher);
        assertEquals("active",runs.detail(future,student).get("lessonState"));
        assertEquals(true,runs.detail(RunService.runIdFor("future","g2"),outsider).get("classOpen"));
        runs.photo(future,student,photo(),"正面");
        int revision=((Number)runs.detail(future,student).get("revision")).intValue();
        runs.startTask("future",teacher);
        assertEquals(revision,runs.detail(future,student).get("revision"));
        assertEquals(1,list(runs.detail(future,student).get("photos")).size());
        assertEquals(true,runs.detail(runId,student).get("classOpen"));
    }
    String timedTask(String time) {
        db.update("INSERT INTO tasks(id,exp_id,exp_name,time_text) VALUES('timed','TENS','材料拉伸',?)",time);
        db.update("INSERT INTO task_groups VALUES('timed','g1'),('timed','g2')");
        db.update("UPDATE students SET task_id='timed'");
        runs.scheduleTask("timed",List.of("STEEL_TENS"));runs.provision("timed");
        return RunService.runIdFor("timed","g1");
    }
    @Test void studentLoginAutomaticallyOpensDueLessonForEveryGroup() {
        String id=timedTask(java.time.Instant.now().minusSeconds(3600).toString());
        Map<String,Object> studentInfo=new LinkedHashMap<>(Map.of("sid","s1","taskId","timed"));
        Map<String,Object> snapshot=body("student",studentInfo);
        runs.enrichStudentSession(snapshot);
        assertEquals("active",studentInfo.get("lessonState"));assertEquals(true,studentInfo.get("classOpen"));
        assertFalse(str(studentInfo.get("scheduledStartAt")).isBlank());
        assertEquals(true,runs.classroom(RunService.runIdFor("timed","g2"),outsider).get("classOpen"));
        assertEquals("automatic",runs.detail(id,student).get("startMode"));
    }
    @Test void dueTimeIsEnforcedByCollectionApiAndBackgroundPollWithoutTeacherAction() throws Exception {
        String id=timedTask(java.time.Instant.now().plusSeconds(3600).toString());
        assertEquals("scheduled",runs.classroom(id,student).get("lessonState"));
        assertEquals(409,assertThrows(ApiException.class,()->runs.photo(id,student,photo(),"正面")).getStatus());
        db.update("UPDATE tasks SET time_text=? WHERE id='timed'",java.time.Instant.now().minusSeconds(60).toString());
        assertEquals(403,assertThrows(ApiException.class,()->runs.detail(id,outsider)).getStatus());
        assertEquals("scheduled",JsonUtil.readMap(db.queryForObject("SELECT payload FROM task_configs WHERE task_id='timed'",String.class),Map.of()).get("lessonState"));
        runs.photo(id,student,photo(),"正面");
        assertEquals("active",runs.classroom(id,mate).get("lessonState"));
        assertEquals(1,list(runs.detail(id,student).get("photos")).size());
    }
    @Test void scoreConfirmationBelongsToEachStudentAndExpiresAfterCorrection() throws Exception {
        legacyArchive();configure();
        assertEquals(409,assertThrows(ApiException.class,()->classroom.confirm(runId,student,Map.of("scoreVersion",0))).getStatus());
        teaching.control(runId,teacher,body("action","close"));
        classroom.confirm(runId,student,Map.of("scoreVersion",0));
        assertEquals(true,runs.detail(runId,student).get("myScoreConfirmed"));
        assertEquals(false,runs.detail(runId,mate).get("myScoreConfirmed"));
        classroom.confirm(runId,mate,Map.of("scoreVersion",0,"action","dispute","reason","扣分项目有误"));
        assertEquals("disputed",map(runs.detail(runId,mate).get("myConfirmation")).get("status"));
        assertFalse(runs.detail(runId,teacher).containsKey("confirmationMembers"));
        teaching.control(runId,teacher,body("action","open"));
        var deductionBody=body("items",List.of("door"));deductionBody.put("reason","操作核查");teaching.deduction(runId,teacher,deductionBody);
        teaching.control(runId,teacher,body("action","close"));
        assertEquals(false,runs.detail(runId,student).get("myScoreConfirmed"));
        assertThrows(ApiException.class,()->classroom.confirm(runId,student,Map.of("scoreVersion",0)));
        classroom.confirm(runId,student,Map.of("scoreVersion",runs.detail(runId,student).get("scoreVersion")));
        assertEquals(85.0,map(runs.detail(runId,student).get("myConfirmation")).get("score"));
    }
    void skipTeacherConfirmation() {
        var run=runs.load(runId,teacher,false);run.put("teacherScoreConfirmationRequired",false);
        runs.save(run,teacher,"测试课次跳过教师确认");
    }
    @Test void legacyTasksStillRequireTeacherConfirmationAndCannotOverrideItInSubmission() throws Exception {
        collect();
        assertEquals(true,runs.detail(runId,student).get("teacherScoreConfirmationRequired"));
        var attempt=acceptBody();attempt.put("teacherScoreConfirmationRequired",false);
        assertEquals(409,assertThrows(ApiException.class,()->runs.archive(runId,student,attempt)).getStatus());
        assertEquals(409,assertThrows(ApiException.class,()->classroom.confirm(runId,student,Map.of("scoreVersion",0))).getStatus());
        assertEquals(false,runs.classroom(runId,student).get("scoreReady"));
    }
    @Test void skippingTeacherConfirmationKeepsCollectionEditableThenPublishesOnStudentSubmission() throws Exception {
        skipTeacherConfirmation();configure();
        assertEquals(409,assertThrows(ApiException.class,()->classroom.confirm(runId,student,Map.of("scoreVersion",0))).getStatus());
        assertThrows(ApiException.class,()->runs.archive(runId,student,acceptBody()));
        assertEquals(true,runs.detail(runId,teacher).get("classOpen"));
        collect();
        assertEquals(true,runs.classroom(runId,student).get("scoreReady"));
        assertEquals(true,runs.detail(runId,student).get("classOpen"));
        runs.photo(runId,student,photo(),"侧面");
        assertEquals(2,list(runs.detail(runId,student).get("photos")).size());
        teaching.deduction(runId,teacher,body("items",List.of("door")));
        var result=runs.archive(runId,student,acceptBody());
        assertEquals(85.0,result.get("operationScore"));assertEquals(true,result.get("archived"));
        assertEquals(false,result.get("classOpen"));assertEquals("automatic",result.get("scorePublicationMode"));
        assertNotNull(result.get("scorePublishedAt"));assertEquals(true,result.get("myScoreConfirmed"));
        assertEquals(false,runs.detail(runId,mate).get("myScoreConfirmed"));
        classroom.confirm(runId,mate,Map.of("scoreVersion",result.get("scoreVersion")));
        assertEquals(true,runs.detail(runId,mate).get("myScoreConfirmed"));
        assertThrows(ApiException.class,()->teaching.deduction(runId,teacher,body("items",List.of("door"))));
        assertThrows(ApiException.class,()->runs.photo(runId,student,photo(),"补充"));
        uploadReport(student);teaching.submit(runId,student,Map.of("requestId","without-teacher-approval"));
        assertEquals(1,list(runs.detail(runId,student).get("reports")).size());
    }
    @Test void automaticConfirmationRejectsChangedScoresWithoutPublishingOrArchiving() throws Exception {
        skipTeacherConfirmation();configure();collect();
        int viewed=ClassroomService.version(runs.load(runId,teacher,false));
        teaching.deduction(runId,teacher,body("items",List.of("door")));
        var stale=acceptBody();stale.put("scoreVersion",viewed);
        assertEquals(409,assertThrows(ApiException.class,()->runs.archive(runId,student,stale)).getStatus());
        assertEquals(409,assertThrows(ApiException.class,()->classroom.confirm(runId,student,Map.of("scoreVersion",viewed))).getStatus());
        var current=runs.detail(runId,student);
        assertEquals(true,current.get("classOpen"));assertNull(current.get("scorePublishedAt"));
        assertFalse(Boolean.TRUE.equals(current.get("archived")));
        runs.archive(runId,student,acceptBody());
        assertEquals(85.0,runs.detail(runId,student).get("operationScore"));
    }
    @Test void automaticScoreConfirmationCanBeCorrectedAndReconfirmedWithoutManualPublication() throws Exception {
        skipTeacherConfirmation();configure();collect();
        classroom.confirm(runId,student,Map.of("scoreVersion",0));
        assertEquals("automatic",runs.detail(runId,teacher).get("scorePublicationMode"));
        teaching.control(runId,teacher,body("action","open"));
        assertEquals(false,runs.detail(runId,student).get("myScoreConfirmed"));
        teaching.deduction(runId,teacher,body("items",List.of("door")));
        runs.archive(runId,student,acceptBody());
        assertEquals(85.0,runs.detail(runId,student).get("operationScore"));
        assertEquals(true,runs.detail(runId,student).get("myScoreConfirmed"));
    }
    @Test void skippedConfirmationSupportsRetakesAndKeepsTheTaskPolicy() throws Exception {
        skipTeacherConfirmation();collect();
        review.requestRetake(runId,student,Map.of("reason","重新核对操作"));
        assertEquals("automatic",runs.detail(runId,teacher).get("scorePublicationMode"));
        assertEquals(409,assertThrows(ApiException.class,()->runs.archive(runId,mate,acceptBody())).getStatus());
        var retake=body("name","补做组");retake.put("reason","按学生申请安排");retake.put("members",List.of("s1"));
        var child=(Map<String,Object>)review.createRetake(runId,teacher,retake);
        assertEquals(false,child.get("teacherScoreConfirmationRequired"));
        assertEquals(true,child.get("classOpen"));assertEquals(false,child.get("scoreReady"));
    }
    @Test void skippedConfirmationRequiresEverySelectedTrialAndCannotSkipLessonStart() throws Exception {
        var original=runs.load(runId,teacher,false);
        original.put("expId",ExperimentCatalog.COMBINED);original.put("requiredTrials",List.of("STEEL_TENS","CAST_TENS"));
        original.put("teacherScoreConfirmationRequired",false);original.put("lessonState","scheduled");original.put("classOpen",false);
        db.update("UPDATE experiment_runs SET payload=? WHERE id=?",JsonUtil.write(original),runId);
        assertEquals(409,assertThrows(ApiException.class,()->classroom.confirm(runId,student,Map.of("scoreVersion",0))).getStatus());
        assertEquals(409,assertThrows(ApiException.class,()->runs.archive(runId,student,acceptBody())).getStatus());
        original.put("lessonState","active");original.put("classOpen",true);
        db.update("UPDATE experiment_runs SET payload=? WHERE id=?",JsonUtil.write(original),runId);
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(new org.springframework.web.context.request.ServletRequestAttributes(request));
        try {
            request.setParameter("trial","STEEL_TENS");collect();
            assertEquals(false,runs.classroom(runId,student).get("scoreReady"));
            assertThrows(ApiException.class,()->runs.archive(runId,student,acceptBody()));
            assertEquals(409,assertThrows(ApiException.class,()->classroom.confirm(runId,student,Map.of("scoreVersion",0))).getStatus());
            request.setParameter("trial","CAST_TENS");collect();
            var result=runs.archive(runId,student,acceptBody());
            assertEquals("automatic",result.get("scorePublicationMode"));assertEquals(true,result.get("archived"));
            assertEquals(2,list(result.get("trialItems")).size());
        } finally {org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();}
    }
    @Test void personalReportSubmissionWaitsForTeacherAndStudentScoreConfirmation() throws Exception {
        legacyArchive();
        assertEquals(false,runs.detail(runId,student).get("myScoreConfirmed"));
        uploadReport(student);
        assertEquals(409,assertThrows(ApiException.class,()->teaching.submit(runId,student,Map.of("requestId","before-teacher"))).getStatus());
        teaching.control(runId,teacher,body("action","close"));
        assertEquals(409,assertThrows(ApiException.class,()->teaching.submit(runId,student,Map.of("requestId","before-student"))).getStatus());
        classroom.confirm(runId,student,Map.of("scoreVersion",runs.detail(runId,student).get("scoreVersion")));
        teaching.submit(runId,student,Map.of("requestId","report-before-score-confirmation"));
        var detail=runs.detail(runId,student);
        assertEquals(1,list(detail.get("reports")).size());
        assertEquals(true,detail.get("myScoreConfirmed"));
    }
    @Test void gradebookListsAllExperimentsAndPublishedStudentScores() throws Exception {
        db.update("UPDATE students SET major='土木工程' WHERE sid='s1'");
        legacyArchive();submit(student,"gradebook-report");
        var report=list(runs.detail(runId,teacher).get("reports")).get(0);
        var gradeBody=body("action","grade");gradeBody.put("score",91);gradeBody.put("comment","报告完整");
        teaching.review(runId,str(report.get("id")),teacher,gradeBody);
        var gradebook=desk.gradebook(teacher);
        assertEquals(3,list(gradebook.get("experiments")).size());
        var row=list(gradebook.get("students")).stream().filter(s->"s1".equals(s.get("sid"))).findFirst().orElseThrow();
        assertEquals("土木工程",row.get("major"));
        var score=map(map(row.get("scores")).get(ExperimentCatalog.COMBINED));
        assertEquals(100.0,score.get("operationScore"));assertEquals(91.0,score.get("reportScore"));assertEquals("已完成",score.get("status"));
        assertThrows(ApiException.class,()->desk.gradebook(student));
    }
    @Test void completedGroupAppearsInTeacherQueueBeforePublishedScoreDecision() throws Exception {
        configure();
        var beforeArchiveBody=body("items",List.of("door"));beforeArchiveBody.put("reason","未按规范操作");
        teaching.deduction(runId,teacher,beforeArchiveBody);
        assertEquals(85.0,runs.detail(runId,student).get("operationScore"));
        legacyArchive();
        var finalRecord=runs.detail(runId,student);
        assertEquals(85.0,finalRecord.get("operationScore"));assertEquals(1,list(finalRecord.get("deductions")).size());
        var summary=runs.runs(teacher).stream().filter(item->runId.equals(item.get("id"))).findFirst().orElseThrow();
        assertEquals(true,summary.get("collectionComplete"));assertEquals(1,summary.get("completedTrials"));assertEquals(1,summary.get("trialTotal"));
        teaching.control(runId,teacher,body("action","close"));
        assertEquals(85.0,runs.detail(runId,student).get("operationScore"));
        classroom.confirm(runId,student,Map.of("scoreVersion",runs.detail(runId,student).get("scoreVersion")));
        assertEquals(409,assertThrows(ApiException.class,()->review.requestRetake(runId,student,Map.of("reason","申请重新操作"))).getStatus());
        review.requestRetake(runId,mate,Map.of("reason","操作结果异常，申请重做"));
        assertEquals("pending",map(runs.detail(runId,teacher).get("retakeRequest")).get("status"));
        assertEquals(409,assertThrows(ApiException.class,()->classroom.confirm(runId,mate,Map.of("scoreVersion",runs.detail(runId,mate).get("scoreVersion")))).getStatus());
    }
    @Test void selectedTrialsAndMeasuredGeometrySurviveReload() throws Exception {
        var original=runs.load(runId,student,false);original.put("expId",ExperimentCatalog.COMBINED);original.put("requiredTrials",List.of("STEEL_TENS"));
        db.update("UPDATE experiment_runs SET payload=? WHERE id=?",JsonUtil.write(original),runId);
        assertEquals(1,list(runs.detail(runId,student).get("trialItems")).size());
        assertThrows(ApiException.class,()->runs.update(runId,student,body("geometry",Map.of("area",0,"gaugeLength",50))));
        runs.update(runId,student,body("geometry",Map.of("area",80,"gaugeLength",50)));
        legacyArchive();
        assertEquals(80.0,map(runs.detail(runId,student).get("geometry")).get("area"));
        assertEquals(true,runs.detail(runId,student).get("archived"));
        assertThrows(ApiException.class,()->runs.validateTrials(List.of()));
    }
    @Test void automaticAcquisitionReadsLatestFileAndRejectsReuse() {
        var original=runs.load(runId,student,false);original.put("expId",ExperimentCatalog.COMBINED);
        db.update("UPDATE experiment_runs SET payload=? WHERE id=?",JsonUtil.write(original),runId);
        var first=runs.importWanceData(runId,student);
        assertEquals(DEVICE_STAMP+".mdb",map(first.get("data")).get("fileName"));
        assertEquals("device_file",map(first.get("data")).get("sourceMode"));
        try {
            var request=new org.springframework.mock.web.MockHttpServletRequest();request.setParameter("trial","CAST_TENS");
            org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(new org.springframework.web.context.request.ServletRequestAttributes(request));
            assertEquals(409,assertThrows(ApiException.class,()->runs.importWanceData(runId,student)).getStatus());
        } finally {org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();}
        String other=str(runs.runs(outsider).get(0).get("id"));
        assertEquals(409,assertThrows(ApiException.class,()->runs.importWanceData(other,outsider)).getStatus());
    }
    @Test void existingCapturesReadNewMetricsFromTheirRetainedFileWithoutReacquisitionOrDatabaseChanges() {
        runs.importWanceData(runId,student);var old=runs.load(runId,teacher,false);
        map(old.get("data")).remove("deviceResults");runs.save(old,teacher,"历史格式记录");
        var detail=runs.detail(runId,student);
        assertEquals(37.5,map(map(detail.get("data")).get("deviceResults")).get("tensileStrength"));
        assertEquals(old.get("revision"),detail.get("revision"));
        assertFalse(map(runs.load(runId,teacher,false).get("data")).containsKey("deviceResults"));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM run_files WHERE kind='data'",Integer.class));
    }
    @Test void expiredAutomaticSourceCannotCreateOrReplaceData() {
        String laterOpening=DEVICE_TIME.plusSeconds(30).toString();
        db.update("UPDATE tasks SET time_text=? WHERE id='task'",laterOpening);
        var missing=assertThrows(ApiException.class,()->runs.importWanceData(runId,student));
        assertEquals(409,missing.getStatus());
        assertTrue(missing.getMessage().contains("开课前的数据不会采集"));
        assertNull(runs.detail(runId,student).get("data"));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM run_files WHERE kind='data'",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM experiment_data_claims",Integer.class));
        db.update("UPDATE tasks SET time_text=? WHERE id='task'",DEVICE_TIME.minusSeconds(3600).toString());
        var captured=map(runs.importWanceData(runId,student).get("data"));
        db.update("UPDATE tasks SET time_text=? WHERE id='task'",laterOpening);
        assertThrows(ApiException.class,()->runs.importWanceData(runId,student));
        assertEquals(captured.get("fileId"),map(runs.detail(runId,student).get("data")).get("fileId"));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM run_files WHERE kind='data'",Integer.class));
    }
    MockMultipartFile wanceUpload(String name) throws Exception {
        return new MockMultipartFile("file",name,"application/x-msaccess",Files.readAllBytes(wance.directory().resolve(DEVICE_STAMP+".mdb")));
    }
    @Test void temporaryFileCaptureUsesNormalDataUndoAndDuplicateRules() throws Exception {
        var captured=runs.importWanceFile(runId,student,wanceUpload(DEVICE_STAMP+".mdb"),"127.0.0.1");
        var data=map(captured.get("data"));
        assertEquals("manual_test_file",data.get("sourceMode"));assertEquals(3,((Number)data.get("pointCount")).intValue());
        assertEquals(DEVICE_TIME.toString(),data.get("experimentAtFromFile"));
        assertThrows(ApiException.class,()->runs.importWanceFile(runId,outsider,wanceUpload(DEVICE_STAMP+".mdb"),"127.0.0.1"));
        String other=str(runs.runs(outsider).get(0).get("id"));
        assertThrows(ApiException.class,()->runs.importWanceFile(other,outsider,wanceUpload(DEVICE_STAMP+".mdb"),"127.0.0.1"));
        runs.undoData(runId,student,Map.of("revision",captured.get("revision"),"fileId",data.get("fileId")));
        var automatic=runs.importWanceData(runId,student);
        assertEquals("device_file",map(automatic.get("data")).get("sourceMode"));
    }
    @Test void temporaryFileCaptureCannotBypassTimeFormatOrClosedRecordAndPreservesExistingData() throws Exception {
        var captured=runs.importWanceData(runId,student);String fileId=str(map(captured.get("data")).get("fileId"));
        assertEquals(409,assertThrows(ApiException.class,()->runs.importWanceFile(runId,student,wanceUpload("2024-04-25-09-24-49.mdb"),"127.0.0.1")).getStatus());
        assertEquals(400,assertThrows(ApiException.class,()->runs.importWanceFile(runId,student,wanceUpload("test.mdb"),"127.0.0.1")).getStatus());
        assertEquals(400,assertThrows(ApiException.class,()->runs.importWanceFile(runId,student,wanceUpload(DEVICE_STAMP+".csv"),"127.0.0.1")).getStatus());
        var invalid=new MockMultipartFile("file",DEVICE_STAMP+".mdb","application/x-msaccess",new byte[]{1,2,3});
        assertEquals(400,assertThrows(ApiException.class,()->runs.importWanceFile(runId,student,invalid,"127.0.0.1")).getStatus());
        assertEquals(fileId,map(runs.detail(runId,student).get("data")).get("fileId"));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM run_files WHERE kind='data'",Integer.class));
        db.update("UPDATE tasks SET time_text='2024-04-25 08:00' WHERE id='task'");
        assertThrows(ApiException.class,()->runs.importWanceFile(runId,student,wanceUpload("2024-04-25-09-24-49.mdb"),"127.0.0.1"));
        db.update("UPDATE tasks SET time_text=? WHERE id='task'",DEVICE_TIME.minusSeconds(3600).toString());
        var record=runs.load(runId,teacher,false);record.put("archived",true);runs.save(record,teacher,"提交记录");
        assertThrows(ApiException.class,()->runs.importWanceFile(runId,student,wanceUpload(DEVICE_STAMP+".mdb"),"127.0.0.1"));
        assertEquals(fileId,map(runs.detail(runId,student).get("data")).get("fileId"));
    }
    @Test void expiredLessonClosesAutomaticAndManualCaptureEvenForFilesGeneratedWithinItsWindow() {
        db.update("UPDATE tasks SET time_text='2024-04-25 08:00' WHERE id='task'");
        assertTrue(assertThrows(ApiException.class,()->runs.importWanceData(runId,student)).getMessage().contains("采集时间已结束"));
        var file=new MockMultipartFile("file","2024-04-25-09-24-49.csv","text/csv","位移,力\n0,0\n1,1000".getBytes(StandardCharsets.UTF_8));
        assertTrue(assertThrows(ApiException.class,()->runs.importData(runId,student,file,2,1,0,"N")).getMessage().contains("采集时间已结束"));
        assertNull(runs.detail(runId,student).get("data"));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM run_files WHERE kind='data'",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM experiment_data_claims",Integer.class));
    }
    @Test void undoDataChecksOwnershipAndCurrentFilePreservesPhotosAndHonorsCaptureDeadline() throws Exception {
        runs.importWanceData(runId,student);runs.photo(runId,student,photo(),"正面");
        var record=runs.load(runId,teacher,false);record.put("analysis",Map.of("result","old"));record.put("fractureSummary",Map.of("result","old"));record.put("geometry",Map.of("area",80));runs.save(record,teacher,"分析测试数据");
        var data=map(record.get("data"));
        var body=new LinkedHashMap<String,Object>(Map.of("revision",record.get("revision"),"fileId",data.get("fileId")));
        assertEquals(403,assertThrows(ApiException.class,()->runs.undoData(runId,outsider,body)).getStatus());
        assertThrows(ApiException.class,()->runs.undoData(runId,student,Map.of("revision",-1,"fileId",data.get("fileId"))));
        assertThrows(ApiException.class,()->runs.undoData(runId,student,Map.of("revision",record.get("revision"),"fileId","changed")));
        // Removing a mistaken capture remains possible after the deadline, but acquiring again does not.
        db.update("UPDATE tasks SET time_text='2024-04-25 08:00' WHERE id='task'");
        var undone=runs.undoData(runId,student,body);
        assertNull(undone.get("data"));assertNull(undone.get("geometry"));assertNull(undone.get("experimentAt"));
        var stored=runs.load(runId,teacher,false);assertNull(stored.get("analysis"));assertNull(stored.get("fractureSummary"));
        assertEquals(1,list(undone.get("photos")).size());assertNotNull(runs.getFile(str(data.get("fileId")),student));
        assertThrows(ApiException.class,()->runs.importWanceData(runId,student));
        db.update("UPDATE tasks SET time_text=? WHERE id='task'",DEVICE_TIME.minusSeconds(3600).toString());
        String other=str(runs.runs(outsider).get(0).get("id"));
        assertThrows(ApiException.class,()->runs.importWanceData(other,outsider));
        var recaptured=runs.importWanceData(runId,student);
        var nextBody=Map.<String,Object>of("revision",recaptured.get("revision"),"fileId",map(recaptured.get("data")).get("fileId"));
        var closed=runs.load(runId,teacher,false);closed.put("classOpen",false);runs.save(closed,teacher,"关闭记录");
        assertThrows(ApiException.class,()->runs.undoData(runId,student,Map.of("revision",closed.get("revision"),"fileId",nextBody.get("fileId"))));
        closed.put("classOpen",true);closed.put("archived",true);runs.save(closed,teacher,"提交记录");
        assertThrows(ApiException.class,()->runs.undoData(runId,student,Map.of("revision",closed.get("revision"),"fileId",nextBody.get("fileId"))));
        assertNotNull(runs.detail(runId,student).get("data"));
    }
    @Test void undoAffectsOnlySelectedTrialAndAllowsCorrectingTheFileToAnotherTrial() {
        var record=runs.load(runId,teacher,false);record.put("expId",ExperimentCatalog.COMBINED);TrialRecords.project(record,"STEEL_TENS");runs.save(record,teacher,"多子实验");
        var steel=runs.importWanceData(runId,student);
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(new org.springframework.web.context.request.ServletRequestAttributes(request));
        try {
            request.setParameter("trial","CAST_TENS");var cast=runs.importData(runId,student,csv(),2,1,0,"N");String castFile=str(map(cast.get("data")).get("fileId"));
            request.setParameter("trial","STEEL_TENS");var current=runs.detail(runId,student);
            var undone=runs.undoData(runId,student,Map.of("revision",current.get("revision"),"fileId",map(steel.get("data")).get("fileId")));
            assertNull(undone.get("data"));assertFalse(Boolean.TRUE.equals(list(undone.get("trialItems")).get(0).get("dataReady")));
            request.setParameter("trial","CAST_TENS");assertEquals(castFile,map(runs.detail(runId,student).get("data")).get("fileId"));
            var corrected=runs.importWanceData(runId,student);assertEquals(DEVICE_STAMP+".mdb",map(corrected.get("data")).get("fileName"));
            request.setParameter("trial","STEEL_TENS");assertThrows(ApiException.class,()->runs.importWanceData(runId,student));
        } finally {org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();}
    }
    @Test void uploadedFilesCannotBypassTimeOrSubtrialReuseChecks() throws Exception {
        byte[] bytes=csv().getBytes();
        assertEquals(409,assertThrows(ApiException.class,()->runs.importData(runId,student,new MockMultipartFile("file","2024-04-24-10-00-00.csv","text/csv",bytes),2,1,0,"N")).getStatus());
        assertEquals(400,assertThrows(ApiException.class,()->runs.importData(runId,student,new MockMultipartFile("file","data.csv","text/csv",bytes),2,1,0,"N")).getStatus());
        var record=runs.load(runId,student,false);record.put("expId",ExperimentCatalog.COMBINED);db.update("UPDATE experiment_runs SET payload=? WHERE id=?",JsonUtil.write(record),runId);
        var file=csv();runs.importData(runId,student,file,2,1,0,"N");
        try {
            var request=new org.springframework.mock.web.MockHttpServletRequest();request.setParameter("trial","CAST_TENS");
            org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(new org.springframework.web.context.request.ServletRequestAttributes(request));
            assertEquals(409,assertThrows(ApiException.class,()->runs.importData(runId,student,file,2,1,0,"N")).getStatus());
            assertNull(runs.detail(runId,student).get("data"));
        } finally {org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();}
    }
    @Test void dataFileCannotBeReusedByAnotherGroup() {
        runs.importData(runId,student,csv(),2,1,0,"N");
        String other=str(runs.runs(outsider).get(0).get("id"));
        assertEquals(409,assertThrows(ApiException.class,()->runs.importData(other,outsider,csv(),2,1,0,"N")).getStatus());
    }
    @Test void reportDeskResolvesMissingMajorAndPreservesHistoricalProfiles() {
        db.update("UPDATE students SET major='土木工程' WHERE sid IN ('s1','s2')");
        db.update("UPDATE students SET major='机械工程' WHERE sid='s3'");
        var roster=desk.roster("task",teacher);
        assertEquals("土木工程",roster.stream().filter(row->"s1".equals(row.get("sid"))).findFirst().orElseThrow().get("major"));
        assertEquals("机械工程",roster.stream().filter(row->"s3".equals(row.get("sid"))).findFirst().orElseThrow().get("major"));
        var run=runs.load(runId,teacher,false);list(run.get("members")).get(0).put("major","历史专业");runs.save(run,teacher,"保留历史成员资料");
        db.update("UPDATE students SET major=NULL WHERE sid='s3'");
        roster=desk.roster("task",teacher);
        assertEquals("历史专业",roster.stream().filter(row->"s1".equals(row.get("sid"))).findFirst().orElseThrow().get("major"));
        assertEquals("",roster.stream().filter(row->"s3".equals(row.get("sid"))).findFirst().orElseThrow().get("major"));
    }
    @Test void reportDeskIncludesWholeTaskAndLocatesOriginalText() throws Exception {
        legacyArchive();submit(student,"desk-1");submit(mate,"desk-2");
        var roster=desk.roster("task",teacher);assertEquals(3,roster.size());
        var reports=list(runs.detail(runId,teacher).get("reports"));String left=str(reports.get(0).get("id")),right=str(reports.get(1).get("id"));
        desk.begin(left,teacher);assertEquals("reviewing",list(runs.detail(runId,teacher).get("reports")).get(0).get("reviewStatus"));
        var comparison=desk.compare(left,right,teacher);assertEquals(true,comparison.get("available"));
        assertEquals(true,comparison.get("sameGroup"));
        assertFalse(list(comparison.get("segments")).isEmpty());
        var segment=list(comparison.get("segments")).get(0);
        assertEquals(segment.get("text"),str(comparison.get("leftText")).substring((Integer)segment.get("leftStart"),(Integer)segment.get("leftEnd")));
        var check=map(desk.check(left,teacher));assertEquals(true,map(check.get("dataConsistency")).get("sameGroupData"));
        assertTrue(check.containsKey("writingAssessment"));assertTrue(check.containsKey("decision"));
        review.ai(runId,left,teacher);
        var aiReport=list(runs.detail(runId,teacher).get("reports")).stream().filter(x->left.equals(x.get("id"))).findFirst().orElseThrow();
        assertEquals("local-fallback",map(aiReport.get("ai")).get("source"));
        assertEquals(runId,map(aiReport.get("runSnapshot")).get("runId"));
        assertEquals("g1",map(aiReport.get("runSnapshot")).get("groupId"));
        var b=body("action","grade");b.put("score",88);b.put("comment","计算过程完整");teaching.review(runId,left,teacher,b);
        desk.check(left,teacher);assertEquals(88.0,list(runs.detail(runId,teacher).get("reports")).get(0).get("finalScore"));
        assertTrue(desk.gradedReport(left,teacher).length>0);
        assertThrows(ApiException.class,()->desk.roster("task",student));
    }
    @Test void studentHomeFollowsWorkflowInsteadOfLegacyStatus() throws Exception {
        Map<String,Object> studentInfo=new LinkedHashMap<>(Map.of("sid","s1","taskId","task","status","assigned"));
        Map<String,Object> session=new LinkedHashMap<>();session.put("student",studentInfo);
        legacyArchive();runs.enrichStudentSession(session);assertEquals("lab_done",studentInfo.get("status"));
        assertEquals(true,studentInfo.get("archived"));assertEquals(true,studentInfo.get("collectionComplete"));
        assertEquals(1,studentInfo.get("trialTotal"));assertEquals(1L,studentInfo.get("completedTrials"));
        assertEquals("none",studentInfo.get("personalReportState"));
        submit(student,"home-report");runs.enrichStudentSession(session);assertEquals("submitted",studentInfo.get("status"));
        assertEquals("submitted",studentInfo.get("personalReportState"));
        assertEquals(2,list(session.get("mates")).size());
        var report=list(runs.detail(runId,student).get("reports")).get(0);
        assertEquals(100.0,map(report.get("runSnapshot")).get("operationScore"));
        assertEquals("confirmed",map(map(report.get("runSnapshot")).get("scoreConfirmation")).get("status"));
        var grade=body("action","grade");grade.put("score",88);grade.put("comment","分析完整");teaching.review(runId,str(report.get("id")),teacher,grade);
        runs.enrichStudentSession(session);assertEquals("graded",studentInfo.get("personalReportState"));assertEquals(88.0,studentInfo.get("personalScore"));
        var b=body("action","return");b.put("comment","补充分析");teaching.review(runId,str(report.get("id")),teacher,b);
        runs.enrichStudentSession(session);assertEquals("lab_done",studentInfo.get("status"));
        assertEquals("returned",studentInfo.get("personalReportState"));assertEquals("补充分析",studentInfo.get("personalComment"));
    }
    @Test void newTaskUsesSelectedTrialsAndPreservesPreviousLesson() {
        db.update("INSERT INTO tasks VALUES('next-task',?,'拉伸压缩实验','第二节')",ExperimentCatalog.COMBINED);
        db.update("INSERT INTO task_groups VALUES('next-task','g1')");
        db.update("UPDATE students SET task_id='next-task' WHERE group_id='g1'");
        runs.configureTask("next-task",runs.validateTrials(List.of("CAST_TENS")));
        runs.provision("next-task");
        assertEquals(2,runs.runs(student).size());
        String nextId=RunService.runIdFor("next-task","g1");
        assertEquals(List.of("CAST_TENS"),runs.detail(nextId,student).get("requiredTrials"));
        assertEquals("task",runs.detail(runId,student).get("taskId"));
    }
    @Test void dispatchHistoryKeepsOriginalStudentsAfterRegrouping() {
        db.execute("ALTER TABLE tasks ADD created_at VARCHAR(40)");
        db.update("UPDATE students SET group_id='new-group',task_id='new-task' WHERE sid='s1'");
        db.update("INSERT INTO experiment_runs(id,task_id,group_id,parent_id,payload,created_at) VALUES('retake','task','g1',?,'{}','2026-09-28')",runId);
        db.update("INSERT INTO run_members(run_id,sid,name) VALUES('retake','extra','重做新增学生')");
        var task = new StoreService(db).listTasks().get(0);
        @SuppressWarnings("unchecked") var members = (List<Map<String,Object>>) task.get("students");
        assertEquals(List.of("s1","s2","s3"), members.stream().map(m -> m.get("sid")).toList());
        assertEquals("学生甲", members.get(0).get("name"));
    }

    Map<String,Object> body(String key,Object value) {var b=new LinkedHashMap<String,Object>();b.put("revision",runs.detail(runId,teacher).get("revision"));b.put(key,value);return b;}
    MockMultipartFile csv() {
        var record=runs.detail(runId,student);
        String time=str(record.get("parentId")).isEmpty()?DEVICE_STAMP:java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss").withZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.Instant.now());
        String tag=runId+"-"+str(record.get("trialId"));
        return new MockMultipartFile("file",time+".csv","text/csv",("位移,力,试次\n0,0,"+tag+"\n1,1000,"+tag+"\n2,2000,"+tag).getBytes(StandardCharsets.UTF_8));
    }
    MockMultipartFile photo() throws Exception {var out=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(500,500,BufferedImage.TYPE_INT_RGB),"png",out);return new MockMultipartFile("file","fracture.png","image/png",out.toByteArray());}
    void legacyArchive() throws Exception {
        collect();
        // Compatibility fixture: records submitted by releases that allowed submission before grading.
        var legacy=runs.load(runId,student,false);legacy.put("archived",true);legacy.put("archivedAt",now());legacy.put("status","archived");
        runs.save(legacy,student,"旧版本已提交记录");
    }
    void collect() throws Exception { runs.photo(runId,student,photo(),"正面");runs.importData(runId,student,csv(),2,1,0,"N"); }
    Map<String,Object> acceptBody() { var b=body("scoreVersion",runs.detail(runId,student).get("scoreVersion"));return b; }
    void configure() {var s=new LinkedHashMap<>(teaching.settings());s.put("catalogConfirmed",true);s.put("catalog",List.of(Map.of("id","door","label","开门","points",15),Map.of("id","order","label","纪律","points",10)));teaching.settings(teacher,s);}
    void submit(Actor a,String key) throws Exception {
        if(Boolean.TRUE.equals(runs.detail(runId,a).get("classOpen"))) teaching.control(runId,teacher,body("action","close"));
        classroom.confirm(runId,a,Map.of("scoreVersion",runs.detail(runId,a).get("scoreVersion")));
        uploadReport(a);
        teaching.submit(runId,a,Map.of("requestId",key));
    }
    void uploadReport(Actor a) throws Exception {
        try(var doc=new org.apache.poi.xwpf.usermodel.XWPFDocument();var out=new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("实验分析与结论："+"根据实验数据分析材料受力过程并结合试件断口的宏观特征说明实验观察与结果。".repeat(8));doc.write(out);
            teaching.uploadReport(runId,a,new MockMultipartFile("file","报告.docx","application/octet-stream",out.toByteArray()));
        }
    }
    @Test void photosKeepAllAnglesAndRepeatedShotsUntilExplicitRemoval() throws Exception {
        for (String angle : List.of("正面", "侧面", "斜面", "补充", "正面")) {
            runs.photo(runId,student,photo(),angle);
        }
        var photos=list(runs.detail(runId,mate).get("photos"));
        assertEquals(List.of("正面", "侧面", "斜面", "补充", "正面"),photos.stream().map(p->p.get("angle")).toList());
        String removedId=str(photos.get(1).get("id"));
        runs.removePhoto(runId,removedId,student);
        var remaining=list(runs.detail(runId,mate).get("photos"));
        assertEquals(4,remaining.size());
        assertFalse(remaining.stream().anyMatch(p->removedId.equals(p.get("id"))));
        assertNotNull(runs.getFile(removedId,student));
    }
    @Test void photoBeforeDataAndArchiveGuards() throws Exception {
        runs.photo(runId,student,photo(),"正面");assertEquals(1,list(runs.detail(runId,mate).get("photos")).size());
        assertThrows(ApiException.class,()->runs.archive(runId,student,body("unused",0)));
        assertEquals("pending",runs.runs(outsider).get(0).get("status"));
        legacyArchive();var r=runs.detail(runId,student);assertEquals(2.0,map(r.get("data")).get("maxF"));assertTrue((Boolean)r.get("archived"));
        assertThrows(ApiException.class,()->runs.importData(runId,student,csv(),2,1,0,"N"));
    }
    @Test void teacherMustConfirmDeductionsBeforeStudentAcceptsAndArchives() throws Exception {
        assertEquals(409,assertThrows(ApiException.class,()->teaching.control(runId,teacher,body("action","close"))).getStatus());
        collect();configure();
        var deduction=body("items",List.of("door"));deduction.put("reason","未按规范操作");teaching.deduction(runId,teacher,deduction);
        assertEquals(409,assertThrows(ApiException.class,()->runs.archive(runId,student,acceptBody())).getStatus());
        teaching.control(runId,teacher,body("action","close"));
        assertFalse(Boolean.TRUE.equals(runs.detail(runId,student).get("archived")));
        assertEquals(85.0,runs.detail(runId,student).get("operationScore"));
        assertEquals(409,assertThrows(ApiException.class,()->runs.importData(runId,student,csv(),2,1,0,"N")).getStatus());
        var result=runs.archive(runId,student,acceptBody());
        assertEquals(true,result.get("archived"));assertEquals(true,result.get("myScoreConfirmed"));
        assertEquals(false,runs.detail(runId,mate).get("myScoreConfirmed"));
        assertEquals(85.0,map(result.get("myConfirmation")).get("score"));
    }
    @Test void noDeductionsCanBeConfirmedAsFullMarksBeforeStudentSubmits() throws Exception {
        collect();
        teaching.control(runId,teacher,body("action","close"));
        var result=runs.detail(runId,student);
        assertEquals(100.0,result.get("operationScore"));
        assertTrue(list(result.get("deductions")).isEmpty());
        assertEquals(false,result.get("classOpen"));
        assertFalse(Boolean.TRUE.equals(result.get("archived")));
        assertEquals(false,result.get("myScoreConfirmed"));
    }
    @Test void studentCanRequestRetakeBeforeSubmittingAndTeacherCanArrangeIt() throws Exception {
        collect();teaching.control(runId,teacher,body("action","close"));
        review.requestRetake(runId,student,Map.of("reason","希望重新完成操作"));
        assertFalse(Boolean.TRUE.equals(runs.detail(runId,student).get("archived")));
        assertEquals(409,assertThrows(ApiException.class,()->runs.archive(runId,mate,acceptBody())).getStatus());
        var body=body("name","重做小组");body.put("members",List.of("s1"));body.put("reason","批准学生重做申请");
        var child=map(review.createRetake(runId,teacher,body));
        assertNotEquals(runId,child.get("id"));assertEquals(runId,child.get("parentId"));
        assertTrue(list(runs.detail(runId,student).get("photos")).size()>0);
        assertEquals("arranged",map(runs.detail(runId,student).get("retakeRequest")).get("status"));
    }
    @Test void scoreChangesInvalidateAnEarlierDecisionAndCannotBeAcceptedSilently() throws Exception {
        collect();configure();teaching.control(runId,teacher,body("action","close"));
        var viewed=acceptBody();
        teaching.control(runId,teacher,body("action","open"));
        var deduction=body("items",List.of("door"));deduction.put("reason","补充核对现场操作");teaching.deduction(runId,teacher,deduction);
        teaching.control(runId,teacher,body("action","close"));
        viewed.put("revision",runs.detail(runId,student).get("revision"));
        assertEquals(409,assertThrows(ApiException.class,()->runs.archive(runId,student,viewed)).getStatus());
        assertFalse(Boolean.TRUE.equals(runs.detail(runId,student).get("archived")));
        assertFalse(Boolean.TRUE.equals(runs.detail(runId,student).get("myScoreConfirmed")));
        runs.archive(runId,student,acceptBody());
    }
    @Test void decliningRetakeRestoresTheStudentDecisionWithoutChangingData() throws Exception {
        collect();teaching.control(runId,teacher,body("action","close"));
        review.requestRetake(runId,student,Map.of("reason","希望重做"));
        assertEquals(403,assertThrows(ApiException.class,()->review.rejectRetake(runId,student,body("reason","自行处理"))).getStatus());
        var photos=runs.detail(runId,student).get("photos");
        review.rejectRetake(runId,teacher,body("reason","已复核，按本次操作记录计分"));
        assertEquals("rejected",map(runs.detail(runId,student).get("retakeRequest")).get("status"));
        assertEquals(photos,runs.detail(runId,student).get("photos"));
        runs.archive(runId,student,acceptBody());
    }
    @Test void combinedTaskKeepsFourTrialsSeparateAndSubmitsOneReport() throws Exception {
        Map<String,Object> original=runs.load(runId,student,false);
        original.put("expId",ExperimentCatalog.COMBINED);original.put("expName","拉伸压缩实验");
        db.update("UPDATE experiment_runs SET payload=? WHERE id=?",JsonUtil.write(original),runId);
        try {
            for(String trial:ExperimentCatalog.TRIAL_IDS) {
                var request=new org.springframework.mock.web.MockHttpServletRequest();request.setParameter("trial",trial);
                org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(new org.springframework.web.context.request.ServletRequestAttributes(request));
                assertNull(runs.detail(runId,student).get("data"));
                runs.importData(runId,student,csv(),2,1,0,"N");runs.photo(runId,student,photo(),"正面");
                runs.update(runId,student,Map.of("revision",runs.detail(runId,student).get("revision"),"specimenId",trial));
                if(!trial.equals(ExperimentCatalog.TRIAL_IDS.get(3)))assertThrows(ApiException.class,()->runs.archive(runId,student,body("unused",0)));
            }
            var detail=runs.detail(runId,student);
            assertEquals(4,list(detail.get("trialItems")).size());
            for(var item:list(detail.get("trialItems")))assertEquals(item.get("id"),item.get("specimenId"));
            assertTrue(list(detail.get("trialItems")).stream().noneMatch(item->item.containsKey("operationScore")));
            assertEquals(4,list(detail.get("trialItems")).stream().map(t->map(t.get("data")).get("fileId")).distinct().count());
            teaching.control(runId,teacher,body("action","close"));
            runs.archive(runId,student,acceptBody());
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM run_archives WHERE run_id=?",Integer.class,runId));
            assertEquals(100.0,runs.detail(runId,student).get("operationScore"));
            assertThrows(ApiException.class,()->runs.archive(runId,student,body("unused",0)));
            submit(student,"combined-report");
            var reports=list(runs.detail(runId,student).get("reports"));assertEquals(1,reports.size());
            assertEquals(4,map(map(reports.get(0).get("runSnapshot")).get("trials")).size());
            assertThrows(ApiException.class,()->runs.importData(runId,student,csv(),2,1,0,"N"));
        } finally { org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes(); }
    }
    @Test void foreignRunAndReportFilesAreProtected() throws Exception {
        assertEquals(403,assertThrows(ApiException.class,()->runs.detail(runId,outsider)).getStatus());
        legacyArchive();submit(student,"request-1");var r=runs.detail(runId,student);String fid=str(list(r.get("reports")).get(0).get("fileId"));
        assertEquals(403,assertThrows(ApiException.class,()->runs.getFile(fid,mate)).getStatus());assertEquals(0,list(runs.detail(runId,mate).get("reports")).size());
        assertNotNull(runs.getFile(fid,teacher).get("contents"));
    }
    @Test void classroomScoreAlwaysFollowsRecordedDeductions() throws Exception {
        legacyArchive();configure();var b=body("items",List.of("door"));b.put("reason","实验运行时尝试打开保护罩");teaching.deduction(runId,teacher,b);
        assertEquals(85.0,runs.detail(runId,student).get("operationScore"));
        b=body("action","grade");b.put("score",92);b.put("comment","复核后调整");b.put("reason","现场复核");teaching.control(runId,teacher,b);
        b=body("items",List.of("order"));b.put("reason","打闹");teaching.deduction(runId,teacher,b);
        var r=runs.detail(runId,student);assertEquals(75.0,r.get("operationScore"));assertEquals(75.0,r.get("calculatedScore"));
        b=body("action","close");b.put("reason","本节课结束");teaching.control(runId,teacher,b);
        var close=body("items",List.of("door"));close.put("reason","新扣分");assertThrows(ApiException.class,()->teaching.deduction(runId,teacher,close));
        assertFalse(runs.detail(runId,student).containsKey("audit"));assertTrue(list(runs.detail(runId,teacher).get("audit")).size()>=4);
    }
    @Test void deductionsAndVoidsAllowOptionalReasonsAndKeepHistory() {
        configure();
        var reasons=List.<Map<String,Object>>of(Map.of(),Map.of("reason",""),Map.of("reason"," \t "),Collections.singletonMap("reason",null),Map.of("reason","  现场核对  "));
        for(var reason:reasons) {
            var add=body("items",List.of("door"));add.putAll(reason);
            teaching.deduction(runId,teacher,add);
            var afterAdd=runs.detail(runId,teacher);
            assertEquals(85.0,afterAdd.get("operationScore"));
            var deductions=list(afterAdd.get("deductions"));
            var deduction=deductions.get(deductions.size()-1);
            assertEquals(str(reason.get("reason")),deduction.get("reason"));
            assertEquals(teacher.id(),deduction.get("by"));assertNotNull(deduction.get("at"));
            var cancel=body("revision",afterAdd.get("revision"));cancel.putAll(reason);
            teaching.voidDeduction(runId,str(deduction.get("id")),teacher,cancel);
            var afterVoid=runs.detail(runId,teacher);
            assertEquals(100.0,afterVoid.get("operationScore"));
            var saved=list(afterVoid.get("deductions"));
            assertEquals(deductions.size(),saved.size());
            var voided=saved.get(saved.size()-1);
            assertEquals(true,voided.get("voided"));
            assertEquals(str(reason.get("reason")),voided.get("voidReason"));
            assertEquals(teacher.id(),voided.get("voidBy"));assertNotNull(voided.get("voidAt"));
        }
    }
    @Test void optionalDeductionReasonsStillRejectOversizedText() {
        configure();
        var add=body("items",List.of("door"));add.put("reason","x".repeat(2001));
        assertEquals(400,assertThrows(ApiException.class,()->teaching.deduction(runId,teacher,add)).getStatus());
        assertTrue(list(runs.detail(runId,teacher).get("deductions")).isEmpty());
        teaching.deduction(runId,teacher,body("items",List.of("door")));
        String did=str(list(runs.detail(runId,teacher).get("deductions")).get(0).get("id"));
        var cancel=body("reason","x".repeat(2001));
        assertEquals(400,assertThrows(ApiException.class,()->teaching.voidDeduction(runId,did,teacher,cancel)).getStatus());
        assertEquals(85.0,runs.detail(runId,teacher).get("operationScore"));
        assertNotEquals(true,list(runs.detail(runId,teacher).get("deductions")).get(0).get("voided"));
    }
    @Test void invalidBatchIsAtomicAndStaleWritesRejected() {
        configure();var bad=body("items",List.of("door","missing"));bad.put("reason","操作");assertThrows(ApiException.class,()->teaching.deduction(runId,teacher,bad));
        assertTrue(list(runs.detail(runId,teacher).get("deductions")).isEmpty());
        var b=body("specimenId","A");runs.update(runId,student,b);b.put("specimenId","B");assertEquals(409,assertThrows(ApiException.class,()->runs.update(runId,mate,b)).getStatus());
    }
    @Test void duplicateSubmissionProducesOneReceiptAndReturnsCreateNewVersions() throws Exception {
        legacyArchive();submit(student,"same-request");teaching.submit(runId,student,Map.of("requestId","same-request"));
        var reports=list(runs.detail(runId,student).get("reports"));assertEquals(1,reports.size());assertNotNull(reports.get(0).get("sha256"));
        var b=body("action","return");b.put("comment","补充分析");teaching.review(runId,str(reports.get(0).get("id")),teacher,b);submit(student,"next-request");
        reports=list(runs.detail(runId,student).get("reports"));assertEquals(2,reports.size());assertEquals(1,reports.get(0).get("version"));assertEquals(2,reports.get(1).get("version"));
    }
    @Test void retakeRosterIncludesAllStudentsAndValidatesRegisteredMembers() {
        db.update("INSERT INTO students(sid,name,task_id,group_id,cls) VALUES('s4','同班学生','other-task','g2','土木一班'),('s5','其他班学生','task','g2','土木二班')");
        var roster=review.retakeStudents(runId,teacher);
        assertTrue(roster.stream().anyMatch(s->"s4".equals(s.get("sid"))));
        assertTrue(roster.stream().anyMatch(s->"s5".equals(s.get("sid"))));
        db.update("UPDATE students SET major='材料工程' WHERE sid='s5'");
        assertEquals("材料工程",review.retakeStudents(runId,teacher).stream().filter(s->"s5".equals(s.get("sid"))).findFirst().orElseThrow().get("major"));
        assertEquals(403,assertThrows(ApiException.class,()->review.retakeStudents(runId,student)).getStatus());
        var b=body("name","重做临时组");b.put("reason","补做");b.put("members",List.of("missing"));
        assertEquals(400,assertThrows(ApiException.class,()->review.createRetake(runId,teacher,b)).getStatus());
        b.put("members",List.of("s1","s4","s5"));
        var child=(Map<String,Object>)review.createRetake(runId,teacher,b);
        assertEquals(3,list(child.get("members")).size());
        assertEquals("材料工程",list(child.get("members")).stream().filter(s->"s5".equals(s.get("sid"))).findFirst().orElseThrow().get("major"));
        assertEquals("other-task",db.queryForObject("SELECT task_id FROM students WHERE sid='s4'",String.class));
    }
    @Test void retakesPreserveHistoryAndDoNotRegroupStudents() throws Exception {
        legacyArchive();var b=body("name","临时组");b.put("reason","现场重新实验");b.put("members",List.of("s1","s3"));
        var child=(Map<String,Object>)review.createRetake(runId,teacher,b);String cid=str(child.get("id"));
        assertEquals(2,child.get("attempt"));assertEquals("g1",db.queryForObject("SELECT group_id FROM students WHERE sid='s1'",String.class));
        assertTrue((Boolean)runs.detail(runId,teacher).get("archived"));assertTrue(list(child.get("photos")).isEmpty());assertEquals(403,assertThrows(ApiException.class,()->runs.detail(cid,mate)).getStatus());
        assertEquals(2,runs.runs(student).size());assertFalse(((List<?>)child.get("adoptedFor")).contains("s1"));
    }
    @Test void similarityFlagsOnlyLaterStudentAndDoesNotChangeScores() throws Exception {
        legacyArchive();submit(student,"one");Thread.sleep(5);submit(mate,"two");review.similarity(runId,teacher);
        var reports=list(runs.detail(runId,teacher).get("reports"));assertFalse((Boolean)map(reports.get(0).get("similarity")).get("flagged"));assertTrue((Boolean)map(reports.get(1).get("similarity")).get("flagged"));
        assertNull(reports.get(1).get("finalScore"));assertFalse(list(runs.detail(runId,mate).get("reports")).get(0).containsKey("similarity"));
    }
    @Test void studentsCannotReadTeacherReference() {
        var b=body("type","ductile");b.put("features","整体颈缩");review.reference(runId,teacher,b);
        assertFalse(runs.detail(runId,student).containsKey("reference"));assertTrue(runs.detail(runId,teacher).containsKey("reference"));
    }
}
