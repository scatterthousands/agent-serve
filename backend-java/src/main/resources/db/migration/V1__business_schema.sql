CREATE TABLE shop_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    display_name VARCHAR(100) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('CUSTOMER', 'SUPPORT', 'ADMIN')),
    active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE product (
    id VARCHAR(36) PRIMARY KEY,
    name VARCHAR(120) NOT NULL,
    brand VARCHAR(80) NOT NULL,
    category VARCHAR(60) NOT NULL,
    description VARCHAR(1200) NOT NULL,
    features_json VARCHAR(1500) NOT NULL,
    scenarios_json VARCHAR(1500) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE
);
CREATE INDEX idx_product_category ON product(category, active);

CREATE TABLE sku (
    code VARCHAR(60) PRIMARY KEY,
    product_id VARCHAR(36) NOT NULL,
    price DECIMAL(12, 2) NOT NULL CHECK (price >= 0),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    FOREIGN KEY (product_id) REFERENCES product(id)
);
CREATE INDEX idx_sku_product ON sku(product_id);

CREATE TABLE inventory (
    sku_code VARCHAR(60) PRIMARY KEY,
    stock INT NOT NULL CHECK (stock >= 0),
    FOREIGN KEY (sku_code) REFERENCES sku(code)
);

CREATE TABLE shop_order (
    id VARCHAR(36) PRIMARY KEY,
    customer_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PAID', 'SHIPPED', 'DELIVERED', 'CANCELLED')),
    created_at TIMESTAMP(6) NOT NULL,
    delivered_at TIMESTAMP(6),
    FOREIGN KEY (customer_id) REFERENCES shop_user(id)
);
CREATE INDEX idx_order_customer ON shop_order(customer_id, created_at);

CREATE TABLE order_item (
    id VARCHAR(36) PRIMARY KEY,
    order_id VARCHAR(36) NOT NULL,
    sku_code VARCHAR(60) NOT NULL,
    item_name VARCHAR(120) NOT NULL,
    price DECIMAL(12, 2) NOT NULL CHECK (price >= 0),
    quantity INT NOT NULL CHECK (quantity > 0),
    UNIQUE (id, order_id),
    FOREIGN KEY (order_id) REFERENCES shop_order(id),
    FOREIGN KEY (sku_code) REFERENCES sku(code)
);
CREATE INDEX idx_item_order ON order_item(order_id);

CREATE TABLE shipment (
    order_id VARCHAR(36) PRIMARY KEY,
    tracking_number VARCHAR(80) NOT NULL UNIQUE,
    carrier VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('IN_TRANSIT', 'DELAYED', 'EXCEPTION', 'DELIVERED')),
    FOREIGN KEY (order_id) REFERENCES shop_order(id)
);

CREATE TABLE shipment_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id VARCHAR(36) NOT NULL,
    happened_at TIMESTAMP(6) NOT NULL,
    description VARCHAR(500) NOT NULL,
    FOREIGN KEY (order_id) REFERENCES shipment(order_id)
);
CREATE INDEX idx_shipment_event_order ON shipment_event(order_id, happened_at);

CREATE TABLE return_policy (
    id INT PRIMARY KEY CHECK (id = 1),
    window_days INT NOT NULL CHECK (window_days BETWEEN 1 AND 365),
    description VARCHAR(1500) NOT NULL
);
INSERT INTO return_policy(id, window_days, description) VALUES
    (1, 7, '已签收商品可在签收后 7 天内申请退货。申请提交后需人工审核；退款状态仅由后续业务处理更新。');

CREATE TABLE return_request (
    id VARCHAR(36) PRIMARY KEY,
    customer_id BIGINT NOT NULL,
    order_id VARCHAR(36) NOT NULL,
    item_id VARCHAR(36) NOT NULL UNIQUE,
    reason VARCHAR(1000) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('REQUESTED', 'APPROVED', 'REJECTED', 'RECEIVED', 'REFUNDED')),
    created_at TIMESTAMP(6) NOT NULL,
    FOREIGN KEY (customer_id) REFERENCES shop_user(id),
    FOREIGN KEY (item_id, order_id) REFERENCES order_item(id, order_id)
);
CREATE INDEX idx_return_customer ON return_request(customer_id, created_at);

CREATE TABLE return_history (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    return_id VARCHAR(36) NOT NULL,
    actor_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    note VARCHAR(1000) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    FOREIGN KEY (return_id) REFERENCES return_request(id),
    FOREIGN KEY (actor_id) REFERENCES shop_user(id)
);
CREATE INDEX idx_return_history ON return_history(return_id, created_at);

CREATE TABLE ticket (
    id VARCHAR(36) PRIMARY KEY,
    customer_id BIGINT NOT NULL,
    order_id VARCHAR(36),
    assignee_id BIGINT,
    category VARCHAR(60) NOT NULL,
    priority VARCHAR(20) NOT NULL CHECK (priority IN ('LOW', 'NORMAL', 'MEDIUM', 'HIGH', 'URGENT')),
    subject VARCHAR(120) NOT NULL,
    summary VARCHAR(1500) NOT NULL,
    suggested_reply VARCHAR(1500) NOT NULL,
    description VARCHAR(2000) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('OPEN', 'IN_PROGRESS', 'RESOLVED', 'CLOSED')),
    created_at TIMESTAMP(6) NOT NULL,
    FOREIGN KEY (customer_id) REFERENCES shop_user(id),
    FOREIGN KEY (order_id) REFERENCES shop_order(id),
    FOREIGN KEY (assignee_id) REFERENCES shop_user(id)
);
CREATE INDEX idx_ticket_customer ON ticket(customer_id, created_at);

CREATE TABLE ticket_message (
    id VARCHAR(36) PRIMARY KEY,
    ticket_id VARCHAR(36) NOT NULL,
    actor_id BIGINT NOT NULL,
    message VARCHAR(2000) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    FOREIGN KEY (ticket_id) REFERENCES ticket(id),
    FOREIGN KEY (actor_id) REFERENCES shop_user(id)
);
CREATE INDEX idx_ticket_message ON ticket_message(ticket_id, created_at);

CREATE TABLE ticket_history (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id VARCHAR(36) NOT NULL,
    actor_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    event VARCHAR(40) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    FOREIGN KEY (ticket_id) REFERENCES ticket(id),
    FOREIGN KEY (actor_id) REFERENCES shop_user(id)
);
CREATE INDEX idx_ticket_history ON ticket_history(ticket_id, created_at);

CREATE TABLE ai_session (
    customer_id BIGINT NOT NULL,
    session_id VARCHAR(80) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY(customer_id, session_id),
    FOREIGN KEY (customer_id) REFERENCES shop_user(id)
);

CREATE TABLE idempotent_operation (
    customer_id BIGINT NOT NULL,
    operation VARCHAR(20) NOT NULL,
    operation_key VARCHAR(100) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    resource_id VARCHAR(36) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY(customer_id, operation, operation_key),
    FOREIGN KEY (customer_id) REFERENCES shop_user(id)
);
