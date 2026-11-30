package com.brunosong.deployment.system.targetagent.service.localview;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 대상 DB의 표를 그대로 보여 준다. 배포가 대상에 실제로 어떻게 들어갔는지 눈으로 확인하려는 로컬 전용 화면이다.
 * 대상 DB 안을 들여다보는 것이라 운영에서는 켜지 않는다(local 프로필에서만 뜬다). 읽기만 한다.
 */
@Profile("local")
@RestController
@RequestMapping("/api/v1/target-db")
public class TargetDbViewController {

    /** 표마다 이만큼만 보여 준다. 전체 행 수는 따로 알려 준다 */
    private static final int MAX_ROWS = 500;

    private final Map<String, DataSource> dataSources;

    public TargetDbViewController(@Qualifier("onlineCampusProdDataSource") DataSource onlineCampusProd,
                                  @Qualifier("onlineCampusDevDataSource") DataSource onlineCampusDev,
                                  @Qualifier("bootcampProdDataSource") DataSource bootcampProd,
                                  @Qualifier("bootcampDevDataSource") DataSource bootcampDev) {
        this.dataSources = Map.of(
                "ONLINE_CAMPUS/PROD", onlineCampusProd,
                "ONLINE_CAMPUS/DEV", onlineCampusDev,
                "BOOTCAMP/PROD", bootcampProd,
                "BOOTCAMP/DEV", bootcampDev);
    }

    public record TableView(String name, long totalRows, List<String> columns, List<List<Object>> rows) {
    }

    /** system 은 ONLINE_CAMPUS 또는 BOOTCAMP, environment 는 PROD 또는 DEV (대상 목록의 값 그대로) */
    @GetMapping("/{system}/{environment}/tables")
    public List<TableView> tables(@PathVariable String system, @PathVariable String environment) throws SQLException {
        DataSource dataSource = dataSources.get(system + "/" + environment);
        if (dataSource == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "없는 대상입니다: " + system + " " + environment);
        }
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        List<TableView> tables = new ArrayList<>();
        for (String table : tableNames(dataSource)) {
            // 표 이름은 DB가 알려 준 것만 쓴다. 요청 값으로 SQL 을 만들지 않는다
            Long total = jdbc.queryForObject("SELECT COUNT(*) FROM \"" + table + "\"", Long.class);
            tables.add(jdbc.query("SELECT * FROM \"" + table + "\" LIMIT " + MAX_ROWS,
                    (ResultSetExtractor<TableView>) rs -> toTableView(table, total == null ? 0 : total, rs)));
        }
        return tables;
    }

    /** 사용자 표만. 마이그레이션 기록 표는 뺀다 */
    private static List<String> tableNames(DataSource dataSource) throws SQLException {
        List<String> names = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
             ResultSet rs = connection.getMetaData().getTables(null, "PUBLIC", "%", new String[]{"TABLE", "BASE TABLE"})) {
            while (rs.next()) {
                String name = rs.getString("TABLE_NAME");
                if (!name.equalsIgnoreCase("flyway_schema_history")) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private static TableView toTableView(String table, long total, ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            columns.add(meta.getColumnLabel(i));
        }
        List<List<Object>> rows = new ArrayList<>();
        while (rs.next()) {
            List<Object> row = new ArrayList<>();
            for (int i = 1; i <= columns.size(); i++) {
                Object value = rs.getObject(i);
                // 날짜 같은 값은 화면에서 그대로 읽을 수 있게 글자로 보낸다
                row.add(value == null || value instanceof Number || value instanceof Boolean ? value : value.toString());
            }
            rows.add(row);
        }
        return new TableView(table, total, columns, rows);
    }
}
