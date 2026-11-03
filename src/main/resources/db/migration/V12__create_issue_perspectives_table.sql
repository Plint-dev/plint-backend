-- AI 참고 선택지(ISS-05)와 함께 만드는 관점별 입장. 이슈를 처음 열 때 선택지(issue_options)와 같이 저장
CREATE TABLE issue_perspectives
(
    issue_perspective_id BIGINT GENERATED ALWAYS AS IDENTITY,
    issue_id             BIGINT      NOT NULL,
    order_no             SMALLINT    NOT NULL,
    view                 VARCHAR(20) NOT NULL,
    position             TEXT        NOT NULL,
    risk                 TEXT        NOT NULL,
    CONSTRAINT pk_issue_perspectives PRIMARY KEY (issue_perspective_id),
    CONSTRAINT fk_issue_perspectives_issue_id FOREIGN KEY (issue_id) REFERENCES issues (issue_id) ON DELETE CASCADE,
    CONSTRAINT uq_issue_perspectives_issue_id_view UNIQUE (issue_id, view),
    CONSTRAINT ck_issue_perspectives_view CHECK (view IN ('UX', 'DEV', 'SECURITY', 'PLANNING'))
);

CREATE INDEX idx_issue_options_issue_id ON issue_options (issue_id);
